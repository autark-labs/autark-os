# First run: set up your server and first app

After installation, open the address printed by the installer. On the server itself, this is usually `http://localhost:8082`.

## Claim the appliance

Before the setup wizard opens, Autark-OS asks for a local setup code and a new administrator password. Use the code shown at the end of a fresh interactive installation. If you missed it, run this on the server:

```bash
sudo autark-os admin setup-code
```

Enter that code in the browser and choose a password with at least 12 characters. The browser cannot retrieve the code on its own, and the code disappears after a successful claim. See [Administrator access and recovery](./security-and-admin-access.md) if you lose the password later.

## Complete setup

On **Server**, name your device and check the drive selected during installation. Apps and their data stay on that drive. Setup leaves existing services and files in place.

Choose same-device backups for everyday mistakes, a mounted external drive for protection against app drive failure, or **Configure backups later**. You need a successful backup before you have a restore point. See [Backups and recovery](./backups-and-recovery.md).

Open **Access and optional apps** to request private access or shortlist apps. You can leave the list empty. Choose **Review setup** to save your choices. Reloading resumes at the saved step. Check any warnings, then choose **Finish setup**. Setup installs no apps.

## Enable private access

Open **Access** and choose **Enable private access**. Review the changes and
confirm on the setup card. Autark-OS installs Tailscale on this server if needed
and starts it automatically at boot. If this server is already signed in, it
keeps that connection. Signing in on a different computer does not connect the server.

Choose **Sign in to Tailscale**, approve this server if requested, then return
to Access. If prompted, review MagicDNS and HTTPS in your Tailscale account.
Once connected, Autark-OS automatically creates missing private links for
running apps already set to use private access. Your Tailscale rules control
who can reach them. Local-only apps keep their current settings.
Use **Matrix** to review sharing. If another service already uses a link,
Autark-OS leaves it in place for you to review in **Access**.

Automatic installation needs internet access, systemd and APT. It supports
Debian and Raspberry Pi OS Bookworm or Trixie, and Ubuntu 22.04 or 24.04.
You can continue using local access while setup is pending.

## Install your first app

1. Open **Discover**.
2. Select an app and read its description.
3. Choose **Install**.
4. If Autark-OS flags a problem, review the available options before continuing.
5. When the job finishes, check **My Apps** for any setup steps. Choose **Open** when available. Some apps require their own account.

Starting with beta.27, you can keep browsing and
choose **Add to queue** on another app. **Activity** shows each install.
You can cancel an app while it waits. After a failure, open its entry in
**History** and choose **Review and retry** to check the plan again.

## Try Community apps

The signed Community catalog is optional in beta.27. On the server, run
`sudo systemctl edit autark-os.service` and add the following override.

```ini
[Service]
Environment=AUTARK_CATALOG_COMMUNITY_ENABLED=true
```

Save the file and run `sudo systemctl restart autark-os.service`. Leave
`AUTARK_CATALOG_COMMUNITY_FILE` unset for hosted updates. In **Discover**,
choose **All apps** and then **Community**. Review the image, storage,
permissions and upstream setup before accepting the risks. Updates to
the catalog never install an app automatically.

Community apps bind to the server's loopback address. See the
[catalog guide](https://github.com/autark-labs/community-catalog/blob/main/OPERATIONS.md#review-in-discover)
for private access. Keep independent backups. If an app uses generated secrets,
preserve its private `.autark-secrets.env` file alongside its data.

## Understand what you see

- **Managed app** means this server controls the installation. Check **Backups** separately for restore points. New managed-app updates are deferred during the beta.
- **Recovery required**: Autark-OS found app resources it can identify but does not currently manage. Review them before making changes.
- **Blocked**: another service conflicts with an install and must be resolved first.
- **Protected by a restore point**: a completed, verified backup is available.

If anything is unclear, open **Diagnostics** and generate a support report before making a destructive change.
