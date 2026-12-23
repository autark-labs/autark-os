# Companion local connection v1

This is an interoperability specification for Community, Home and Companion.
The [schema](local-connection-v1.schema.json) and [example](local-connection-v1.json)
describe one authenticated server response. The example cannot sign a phone in.
No pairing route, credential, network listener or permission is enabled by this document.

## Compatibility

| Participant | v1 requirement |
| --- | --- |
| Autark-OS | Both editions use the same host contract. Require explicit support for local connection version 1. No released build gains support merely by matching a version number. |
| Android | Minimum API 24 (Android 7.0), target API 36. API 37 was used for the disconnected preview. Physical pairing is pending. |
| iOS | Deployment target 18.2, ARM64. Build and device qualification pending. |

A client must recognize the exact version and all required fields before it uses a response.
Reject unknown fields, states, scopes, duplicate keys and malformed values. Use UTF-8 JSON,
integer seconds since the Unix epoch in UTC and opaque, case-sensitive IDs.
An unsupported server or client requires an update. Never fall back to an admin session,
an editable URL, the legacy connection link or a hosted service. Product availability,
edition and license status confer no member permissions.

## Establishing trust

1. The owner issues a short-lived, single-use invitation for one member and an explicit set of permissions. The server decides expiry and consumes the invitation atomically on acceptance. Refusal, cancellation, expiry or replay grants nothing.
2. Discovery supplies possible addresses only. The phone verifies the local TLS identity against the trusted handoff and confirms the household and member before enrollment. Never accept identity from the first network response alone.
3. Bind the local grant to the installation's existing instance ID (`serverId`), the SHA-256 fingerprint of the verified local server public key (DER SubjectPublicKeyInfo, lowercase hexadecimal `serverKeyId`), and opaque member, phone and grant IDs. No license, Docker, account email or device hardware identifier is needed. A matching string alone cannot authenticate a peer.
4. Address changes and certificate renewal with the same verified identity preserve the binding. A changed server ID or key stops reconnection. Confirm a new invitation through the trusted appliance. A replacement phone also requires a new grant.
5. Keep credentials separate from this snapshot in platform-protected storage. Never include credentials, invitation contents, internal addresses or administrator cookies in the snapshot, visible controls, activity history or diagnostics. Sign-out and unlink clear the local binding and its private cache.

## Authority and scope

The appliance checks the current grant, member, device, resource owner and expiry on **every** operation. The phone cannot authorize a write from a snapshot. Authentication failure halts work. A denied permission must not be retried with a broader identity. Never use an ordinary admin API to work around a denial.

| Scope | Maximum authority |
| --- | --- |
| `photos.submit.own` | Submit an original to the bound member's destination. No browsing, deletion, sharing or overwrite permission. |
| `receipts.read.own` | Read a receipt for a submission from this grant only. A receipt does not establish backup protection. |

Scopes are independent. There is no wildcard, administrator, household-wide or implicit scope. Server policy can restrict access further. The server issues a new grant for a new binding or expiry. Within one grant, increment `revision` on each change to state or scopes. Never reset the revision or reuse a grant ID. A scope change invalidates any cached permission decision.

## Freshness and termination

- Accept only a verified response to the current request for the exact five-part binding. Discard old requests after cancellation, account switch or unlink. Reject lower revisions, backwards server time, changed expiry or conflicting data at the same revision. A rejection leaves access unavailable.
- `active` requires one or more scopes and `checkedAt < expiresAt`. Only a requested, listed scope may appear current. Measure elapsed time monotonically from request start. At `expiresAt - checkedAt` seconds stop treating the grant as live, even during a slow request. The server remains authoritative for actual expiry.
- At 60 seconds, or immediately on lost contact, missing elapsed time, restart or loading from cache, show last contact as stale. Never show a cached success as a live connection. No automatic 60-second polling is required. Refresh on demand before resuming work.
- `expired` requires `checkedAt >= expiresAt`. A revoked grant is invalid immediately regardless of its original deadline. Both terminal states have empty scopes. Remember termination so delayed replies cannot revive the grant. Stop pending transfers, isolate private data and require a fresh handoff. Revocation never deletes server originals.
- A disconnected phone cannot learn about a later revocation until it reconnects. The server still refuses the old grant immediately. Keep queued, received and backed-up states distinct.

## Verification boundary

The Java contract test serializes a reference response against a persisted instance identity. Companion checks the same bytes using its Android host tests and a shared Kotlin test model. Neither implementation is a live authorization service. The public schema covers structure. The tests also cover ordering, time and scope rules that depend on prior state. Trusted LAN transport, enrollment, secure storage and real transfers require separate qualification before enabling any phone action.

## Local discovery and recovery (CE12)

The server implements a temporary identity check. The Companion peer is currently an Android host test. The dashboard has no phone invitation button yet, and the existing private browser invitation does not open a network listener. A successful identity check neither enrolls a phone nor gives it access to files.

Only a verified owner action may start the future phone invitation flow. Pass the original invitation deadline to `LanDiscovery.open`. Use the earlier of that deadline and ten minutes from issue. Never restart discovery on startup, refresh, page navigation or a failed attempt. Close the window on cancellation, replacement, sign-out or revocation. One successful check consumes the discovery proof. Enrollment and permissions remain separate server decisions.

The trusted handoff carries the expected server ID, key fingerprint, random discovery tag, single-use proof and absolute expiry. Treat the entire handoff as private. Do not send it through logs, analytics, a URL, or network discovery. The disposable test substitutes a private local file for an owner-confirmed scan.

1. The host selects a private IPv4 address on its preferred LAN interface. During the window it announces only the protocol version, random tag and temporary TCP port to the local multicast group (`239.255.42.99:47823`, TTL 1). No owner name, grant, server ID, address list, fingerprint or proof appears in the payload.
2. A matching tag identifies a candidate on the same subnet. The client verifies the TLS certificate dates and public key fingerprint from the trusted handoff before sending the expected server ID and proof. The server checks the binding and its own deadline. An invalid attempt grants nothing. The server returns a single acknowledgment on success.
3. The listener binds to that LAN address alone. It does not use the dashboard port, public forwarding, Tailscale or an online directory. The window stops on expiry even when a peer is slow. This first version requires IPv4 multicast and a shared subnet. Guest Wi-Fi isolation, separated networks or blocked multicast can prevent discovery. Keep those restrictions in place if intentional.

### If a server cannot be verified

- **Changed Wi-Fi or address** — put both devices on the same trusted home network. Cancel the old invitation and start a new one from the original server. The address may change. Both identity values must still match.
- **Certificate renewal** — the server renews its local certificate on the next invitation when less than 30 days remain. Renewal keeps the same key. If dates are invalid, check both clocks. Never disable certificate checks.
- **Changed key or server ID** — stop and confirm which appliance is present with the owner. Do not accept a new identity just because the name or address matches. For a legitimate replacement, retire the old grant and use a new owner-confirmed handoff.
- **Incomplete identity** — the server refuses to overwrite a partial identity. During supervised recovery of the same appliance, restore the original instance identity and the complete private `config/lan-identity` directory together from a trusted copy. Keep the directory owner-only (0700) and both files owner-only (0600). Never copy an identity to a second running server or attach it to a support request. If the key was lost or exposed, treat the appliance as a new identity.
- **Expired, cancelled or interrupted** — start a new invitation. A pending proof is kept in memory only and cannot be recovered by restarting the server.
