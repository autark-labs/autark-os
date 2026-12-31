# Autark-OS: Getting Started And Recovery

This guide is included with every release so you can use and recover
Autark-OS without returning to the source repository.

## Open Autark-OS

Open the address printed by the installer. On the host, the usual address is
`http://localhost:8082`. Print the current address later with:

```bash
autark-os url
```

Use the setup code shown by the interactive installer. If needed, retrieve it on the host:

```bash
sudo autark-os admin setup-code
```

Keep this code private.

## Check, Update, And Recover

```bash
autark-os status
autark-os logs
autark-os version
autark-os support-bundle --output ./autark-os-support.tar.gz
autark-os update
autark-os uninstall --plan
sudo autark-os admin reset-password
```

`autark-os update` shows a plan, asks for confirmation, and restores the
previous program files and local database if the new release is unhealthy.
Use `autark-os update check`, `plan`, `status`, or `rollback` for a scoped
Autark-OS update action.

New managed-app updates are deferred for the controlled beta. Autark-OS keeps
existing recovery and rollback records, but does not offer a new update action
or create an update job. Use **My Apps** to operate, back up, recover, or
uninstall a supported managed app. Use `autark-os update` only to update
Autark-OS itself.

Run `autark-os uninstall` in a terminal to review removal. Keeping app data,
local backups, and the database is the default. You can choose to purge the
runtime folder instead; this also deletes local recovery checkpoints, identity,
config, and logs. The command requires you to type `DELETE-AUTARK-OS-DATA`
before applying that choice. External Docker volumes and backup drives remain.
Compose apps block the purge even if stopped. Save any data you need on an independent drive,
then use **My Apps → Manage → Delete app permanently** for each Compose app.
Unfinished or failed app-removal jobs block the final purge.

For automation, review `autark-os uninstall --plan --remove-data`, then apply
with `--yes --remove-data --confirm-delete-data DELETE-AUTARK-OS-DATA`.
The guided flow offers a redacted support report. Automated removal only creates
one when you supply `--support-report /absolute/path/report.tar.gz`; that file
must be outside every removed directory. A failed export stops removal.

Unsafe overlapping directories or mounted filesystems inside removal paths
block uninstall before deletion. Back up and manually correct the layout or
unmount the affected drive before retrying. Password recovery signs out existing
sessions but does not remove apps, backups, or data.

## Change who can reach an app

Open **Access → Apps**. Drag an app to a column or select its card and choose where to move it. Check the address in the destination column, then select **Apply change**. Cancel leaves access unchanged.

- **This server** keeps the web page on the machine running Autark-OS.
- **Home network** allows devices on your local network to connect over HTTP.
- **Tailscale** uses a private HTTPS link. Finish **Tailscale setup** first and check that your device has permission to connect.
- **Home network and Tailscale** keeps the home network link available alongside the private link. **Open** uses Tailscale. Find the separate home network link in **My Apps → Manage**.

Changing the network binding can briefly interrupt the app. Stopped apps stay stopped. Open the card for technical details or follow **Manage app** to edit Compose. Apps without a web page appear under **Other services**. For troubleshooting, open **Diagnostics → Connection checks**.

## Home shortcuts and automatic restart

In **My Apps → Manage**, use **Hide from Home** or **Show on Home** to change the shortcut. Hiding an app leaves it running.
You can also allow an automatic restart when Docker reports the app unhealthy. Enable **Automatic fixes** in **Settings → Applications** for this to work. Stopped apps stay stopped.

## Private Access And Backups

Tailscale is optional for local use. Configure it later in **Access** after the
base installation works. Create a backup before risky changes whenever one is
available. Check the result in **Activity** and verify a restored copy. Autark-OS does not claim that backups are encrypted, and a backup on
the same device does not protect against loss of that device.

## More Help

This directory contains the license, third-party component inventory, support
policy, security reporting guidance, and release notes. For installation help
or product defects, use <https://github.com/autark-labs/autark-os/issues>.
For commercial licensing questions, contact <licensing@autarklabs.com>.

## License At A Glance

Autark-OS CE is source-available under the Autark Community License (ACL) v2.0,
not OSI-approved open source. Personal and internal business use, modification,
free community forks and independent paid installation/support are permitted.
Using CE in a business does not require Pro. Product resale, paid derivatives,
OEM bundles and paid hosted Autark management offerings require a separate
agreement. Third-party applications retain their own licenses. Read
`LICENSE.md`, `COMMERCIAL-LICENSE.md` and `TRADEMARKS.md` in this directory for
the complete terms and branding policy.
