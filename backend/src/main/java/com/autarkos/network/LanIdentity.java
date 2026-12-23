package com.autarkos.network;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** Dedicated LAN key. Never reuse administrator, release or entitlement credentials. */
record LanIdentity(String keyId, SSLContext tls) {
    private static final String ALIAS = "lan";

    static synchronized LanIdentity load(Path config) throws IOException, GeneralSecurityException {
        Path directory = config.resolve("lan-identity");
        if (Files.isSymbolicLink(config)) throw new IOException("Local identity requires a real directory.");
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
            // Publish the pair together. An interrupted first start must not leave a half-written identity.
            Path staging = Files.createTempDirectory(config, "lan-setup-");
            try {
                byte[] random = new byte[32];
                new SecureRandom().nextBytes(random);
                String password = Base64.getEncoder().encodeToString(random);
                issue(staging.resolve("identity.p12"), password, false);
                Files.writeString(staging.resolve("password"), password);
                Files.setPosixFilePermissions(staging.resolve("password"), PosixFilePermissions.fromString("rw-------"));
                Files.move(staging, directory, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(staging.resolve("password"));
                Files.deleteIfExists(staging.resolve("identity.p12"));
                Files.deleteIfExists(staging);
            }
        }
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !Files.getPosixFilePermissions(directory).equals(PosixFilePermissions.fromString("rwx------"))
                || !Files.getOwner(directory).equals(Files.getOwner(config))) {
            throw new IOException("Local identity needs a private directory.");
        }
        Path store = directory.resolve("identity.p12");
        Path passwordFile = directory.resolve("password");
        for (Path file : new Path[]{store, passwordFile}) {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || !Files.getPosixFilePermissions(file).equals(PosixFilePermissions.fromString("rw-------"))
                    || !Files.getOwner(file).equals(Files.getOwner(directory))) {
                throw new IOException("Local identity is incomplete or unsafe. Restore the original identity.");
            }
        }
        String password = Files.readString(passwordFile);
        KeyStore keys = KeyStore.getInstance(store.toFile(), password.toCharArray());
        var certificate = (X509Certificate) keys.getCertificate(ALIAS);
        if (certificate == null) throw new IOException("Local identity certificate is missing.");
        if (certificate.getNotAfter().toInstant().isBefore(Instant.now().plus(30, ChronoUnit.DAYS))) {
            issue(store, password, true);
            keys = KeyStore.getInstance(store.toFile(), password.toCharArray());
            var renewed = (X509Certificate) keys.getCertificate(ALIAS);
            if (!renewed.getPublicKey().equals(certificate.getPublicKey())) {
                throw new GeneralSecurityException("Local identity changed during renewal.");
            }
            certificate = renewed;
        }
        certificate.checkValidity();
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, password.toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate.getPublicKey().getEncoded());
        return new LanIdentity(HexFormat.of().formatHex(digest), tls);
    }

    // keytool is included in the bundled runtime. Keep secrets out of arguments and logs.
    private static void issue(Path target, String password, boolean renew) throws IOException {
        Path work = Files.createTempDirectory(target.getParent(), "issue-");
        Path output = work.resolve("identity.p12");
        try {
            if (renew) Files.copy(target, output);
            var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                    renew ? "-selfcert" : "-genkeypair", "-alias", ALIAS, "-keyalg", "EC",
                    "-groupname", "secp256r1", "-dname", "CN=Autark", "-validity", "365",
                    "-storetype", "PKCS12", "-keystore", output.toString(), "-storepass:env", "LAN_PASS")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("LAN_PASS", password);
            Process process = builder.start();
            try {
                if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IOException("Could not prepare local server identity.");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("Local identity setup interrupted.", interrupted);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
            Files.setPosixFilePermissions(output, PosixFilePermissions.fromString("rw-------"));
            Files.move(output, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(work);
        }
    }
}
