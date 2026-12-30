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

In **Discover**, choose **Community apps** and **Enable Community**.
Autark-OS checks GitHub for a signed catalog now and hourly. To return later,
choose **Community apps** and **Browse Community**. Filter by category,
image publisher or source. Search also matches publisher names.

A signature identifies the catalog publisher. Use these apps at your own risk.
Review the image, storage, permissions and upstream setup before installing.
No app installs automatically. **Disable Community** stops hosted checks and
removes those listings while keeping installed apps and data. An explicit
[server setting](development.md#community-install-policy) takes precedence.

Community apps listen on server loopback. From a different device, choose
**Connection steps** to see how to forward the app over SSH. You need SSH
access to the machine running Autark-OS or a private link from its owner.
See the
[catalog guide](https://github.com/autark-labs/community-catalog/blob/main/OPERATIONS.md#review-in-discover)
for private access. Keep independent backups. If an app uses generated secrets,
preserve its private `.autark-secrets.env` file alongside its data.

## Create a private Custom app

On builds with **Discover → Custom apps**, you can add a private recipe
even if Community is off. Beta.28 still requires the [manual snapshot
workflow](https://github.com/autark-labs/community-catalog/blob/main/OPERATIONS.md#create-your-own-app).

1. Choose **Custom apps**. If recipes already exist, choose **Add a custom app**.
   Enter a name, public image, numbered tag and the HTTP port inside the
   container. For example, try **My toolbox**, `corentinth/it-tools`,
   `2024.10.22-7ca5933` and port `80`. Docker Official Images use
   `library/image`. GitHub images use `ghcr.io/owner/image`.
2. Open **Storage and advanced settings** if the app needs persistent
   folders, managed user IDs, a health check path or generated secrets.
   Add the project and setup links if the registry page lacks instructions.
   Specify only generated secret **names**. Never paste credentials.
3. Choose **Review recipe**. Autark checks the registry for your server's
   architecture and pins the image digest. Review the source, storage and
   network access. If you trust the publisher, check the box and choose
   **Approve and save**. This adds a local listing without installing it.
4. Review the actual installation plan in Discover, including the server-only
   port, and accept the risks before choosing **Install**. Keep independent
   backups of the managed folders and any generated secret file.

For a persistent example, Homebox `sysadminsmedia/homebox` version
`0.27.1` uses port `7745`, folder `inventory` mapped to `/data`,
health check `/api/v1/status` and generated name `HBOX_AUTH_API_KEY_PEPPER`.
Keep it private because registration is open by default.

Reopen **Custom apps** and select a recipe to export it or revoke approval.
An export downloads a contributor manifest locally. Check the public text,
links, paths and proposed ID before sharing it. Revocation removes the
listing and blocks new installs. It keeps the recipe for reapproval.
Use **My Apps** separately for lifecycle actions and recovery. To try
another image or version, create a separate recipe with its own storage.

## Understand what you see

- **Managed app** means this server controls the installation. Check **Backups** separately for restore points. New managed-app updates are deferred during the beta.
- **Recovery required**: Autark-OS found app resources it can identify but does not currently manage. Review them before making changes.
- **Blocked**: another service conflicts with an install and must be resolved first.
- **Protected by a restore point**: a completed, verified backup is available.

If anything is unclear, open **Diagnostics** and generate a support report before making a destructive change.
