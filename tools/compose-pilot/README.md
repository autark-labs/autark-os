# Compose project pilot

Can an owner configure an app without understanding Compose, and can a contributor add a project without changing Core? This experiment covers CE-A and the initial CE-B form. It is outside the appliance, installer and catalog publisher.

## Try it

From this folder with Node 22+ and Yarn Classic, run the following.

```sh
yarn install --frozen-lockfile --ignore-scripts
yarn test
yarn demo
```

Open the generated `demo.html` locally. Try Gogs, select a time zone and change the file owner in Advanced settings. Review and download the result. The four examples without ordinary questions go straight to review. All examples run in the browser without contacting Docker. The demo includes the checked-in sample definitions and the MIT-licensed js-yaml library.

The CLI accepts a source folder, a private output folder, a server port for projects that publish one and optional non-sensitive answers. For example, from this directory on Linux use a fresh lab folder.

```sh
lab=$(mktemp -d)
node cli.js ../../backend/src/main/resources/projects/gogs "$lab/gogs" 18765 '{"ZONE":"America/Toronto","USER_ID":"1201"}'
node cli.js ../../backend/src/main/resources/projects/homebox "$lab/homebox" 18766
node cli.js ../../backend/src/main/resources/projects/mosquitto "$lab/mosquitto"
(cd "$lab/homebox" && docker compose config --quiet)
```

Preparation writes a new Compose file and a private `.env`. It never starts Docker. Repeating with the same project ID and secret names reuses the values and replaces the generated file. Use a separate directory per project. Never edit generated output in place. Restore missing settings before retrying. The example port is explicit and must be free.

## Contract

- [IT-Tools](../../backend/src/main/resources/projects/it-tools/) shows a web service without questions. [Mosquitto](../../backend/src/main/resources/projects/mosquitto/) omits metadata and has no published port.
- [Gogs](../../backend/src/main/resources/projects/gogs/) binds variables to fields with `${KEY}` as the entire environment value. The service variable and field can have different names. Plain values never interpolate host variables.
- [Homebox](../../backend/src/main/resources/projects/homebox/) uses a named volume and a generated secret. [Redmine](../../backend/src/main/resources/projects/redmine/) shares one generated database password between two services and keeps a separate session key.
- `compose.yaml` permits tagged images, simple dependencies, a restart policy, string environment mappings, named volumes and at most one local TCP mapping of the form `127.0.0.1:${HOST_PORT}:8080`. The CLI supplies the host port. Unknown directives are rejected. No build hooks, host mounts, privileged mode, arbitrary commands, external volumes or host networking.
- Optional `autark.yaml` defines a name, description, optional web service and configuration list. Each field has a unique key, label and type. Supported types are text, select, positive integer (number) and generated secret. An advanced field requires a default. Generated fields accept no owner value. Multiple services can reference one field. No executable metadata.
- Never put credentials in labels, free text, arguments, literal environment values or downloads. Only the generated secret type is handled privately. Secret references in downloaded Compose require a separate environment. The CLI generates 48 random bytes per secret and stores hex in an owner-only file. Keep that file with the data. These are local plaintext settings. Docker administrators can inspect container environment values.

## Evidence and limits

A disposable Debian 12.15 AMD64 guest with Docker Compose v5.8.1 accepted all five outputs with `docker compose config -q`. Each project ran separately with `docker compose up -d --pull never`, followed by `docker compose down` retaining volumes and a second start.

| Project | Observed after both starts |
| --- | --- |
| IT-Tools | Web page answered with the application title. |
| Homebox | Status API answered, the database existed and a volume marker and secret remained unchanged. |
| Gogs | Setup page answered and container environment reflected the form. A separate deployment of the browser download confirmed UID 1201 and the Toronto time zone. |
| Redmine | Web page answered. PostgreSQL contained a populated users table and the password matched both containers. |
| Mosquitto | An internal MQTT subscriber received the published test message. No external listener was tested. |

These are representative smoke checks. They do not measure catalog coverage, cross-device access, complete account workflows, backup recovery or security of upstream images. Use trusted sample files in an isolated lab. The prototype has no deployment API, port allocator, ownership database, image inspection or Compose editor. It deliberately leaves CE-C through CE-G open. See the [roadmap](../../docs/roadmap.md).
