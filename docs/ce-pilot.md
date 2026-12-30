# CE-G · Five-project pilot

**Decision for owner review, 30 December 2026.** Stop expanding the CE deployment workflow. All five project types worked with the current form, review and lifecycle controls. Redmine needed clearer first-run instructions. No shared blocker justified another Core feature. Keep the five shapes for regression checks and finish owner verification before release. This sample cannot predict catalog-wide success.

## What worked

Each row passed three separate checks before the use test. Discover rendered the plan for review, Docker Compose validated the saved files, and the queued install succeeded with the expected containers running. Both restart and removal followed by start went through Autark. We repeated the use tests after each operation.

| Project | Rendered plan | Compose valid | Running | Actual use | Restart | Remove and start |
| --- | --- | --- | --- | --- | --- | --- |
| IT-Tools | Straight to review | Yes | 1/1 | Sorted and formatted JSON in the browser | Passed | Passed, stateless |
| Homebox | Inventory volume and generated API key pepper | Yes | 1/1 | Created an item with notes, signed in again and read the item by API key | Item and key worked | Same item, notes and key |
| Gogs | Toronto time zone and file owner ID 1201 | Yes | 1/1 | Verified container settings, completed SQLite setup and created a private repository | Login and README worked | Same README and commit |
| Redmine | Two services, two volumes and two generated secrets | Yes | 2/2 | Saved an issue after initial setup and downloaded its attachment | Issue and file matched | Same issue, description and file contents |
| Mosquitto | No web link or published port | Yes | 1/1 | A separate client on the project network received a unique MQTT payload via `broker:1883` | Passed | Passed, no persistence configured |

All four **My Apps** web links opened in Chromium on the host before and after recreation. The apps used automatically assigned ports 18080–18083. PostgreSQL and the broker had no host bindings. Redmine and PostgreSQL received matching database credentials. Autark returned logs for each of the six services.

## Findings and limits

- **Redmine** returned HTTP 500 on the new issue form when the first project had zero trackers. Change the initial admin password, then load the default configuration in **Administration** before creating a project. The next project had three trackers. Loading defaults alone left the first project unchanged. Selecting the trackers under its **Settings → Issue tracking** restored the form. The listing now explains the order.
- **Gogs** requires its own setup wizard. Choose SQLite, enter the advertised URL and create an administrator. An initial Basic Auth API attempt returned 401. The verified path used web login and repository creation. Git over SSH was outside the test.
- **Homebox** browser sessions can confound a key test. An initial post-revocation check in the signed-in context was inconclusive. We repeated the full lifecycle with a fresh key and a cookie-free client. The key returned the original item with HTTP 200 before restart, after restart and after recreation. An invalid key returned 401. Revocation returned 204 and an isolated client could no longer use the key.
- **Storage** survived for all four declared named volumes. Docker also created anonymous volumes for Gogs `/backup` and Mosquitto `/mosquitto/data` and `/mosquitto/log`. Removal left all three empty and unattached. Start used new ones. Declare a named volume for any directory that must survive. Avoid automatic pruning.
- **Reachability** was tested with LAN access inside an isolated Debian 12.15 AMD64 guest. Host Chromium used a SOCKS tunnel to reach the guest's advertised address on its private network. Physical LAN routing, Tailscale access from a laptop, broker access from external devices and backup restoration remain separate checks.

## Repeating the pilot

The integrated build used a fresh runtime directory, two virtual CPUs, 3 GiB RAM and Docker Compose v5.8.1. The only subsequent template change was Redmine's description. Local commands from `backend/` succeeded.

```sh
./gradlew --offline --max-workers=2 bootJar
./gradlew --offline --max-workers=2 test --tests '*ComposePlanTests' --tests '*ComposeControllerTests'
```

The second command ran after the copy change. All 28 tests passed.

1. On an isolated host, install the five packaged entries through Discover. Choose LAN for the four web apps on a trusted test network. Set Gogs to `America/Toronto` and owner ID `1201`. Use synthetic accounts and data. Record the item, key, commit, issue and file for comparison.
2. In each saved project directory run `docker compose -p "$project" -f compose.yaml config --quiet` with its actual Compose project name. Compare the rendered plan with Docker's running services and port bindings. Check service logs, then exercise each app as above.
3. Use the authenticated project actions under `POST /api/discover/projects/{id}/{action}` with an empty JSON object. For each of `restart`, `remove` and `start`, wait for each job to succeed before checking state. Restart changed all six start times and preserved container IDs. Rerun the use tests.
4. After removal, all five projects showed **Not started**. No project containers, networks or web listeners remained. The saved Compose and environment files were byte-identical. Volume names and creation times matched for all four named volumes and an unrelated control volume.
5. Start the saved projects. Require six new container IDs and repeat the use tests with the original data and credentials. Revoke test keys and discard the isolated guest.

IT-Tools, Homebox and Gogs used the digests in the packaged templates. The three tagged images resolved as follows.

| Image | Digest |
| --- | --- |
| `redmine:6-alpine` | `sha256:be6104b56033fb5b1cabcaf9a4ccf8ee4bd55acb0d8af050abd9edd5667fddea` |
| `postgres:16-alpine` | `sha256:e7642ac3e515e24afb33f63eb6a21f3326e4c0ae6110129f5ef206ee48502c93` |
| `eclipse-mosquitto:2` | `sha256:fa12172a051310efe5bcb7a6a11b77bd5faacb82cbacd7742aa758bf024fd8e4` |
