# Bouteiller plugin

Jenkins plugin of [Bouteiller](https://bouteiller.mannocci.fr), the Jenkins client for iPhone and iPad
([App Store](https://apps.apple.com/app/id6828097946?ppid=386edd53-2e0e-4db6-808b-ec8c397e36bf)). Optional: the app
works without it. It brings:

- **Push notifications**: build started, succeeded, failed (with the failed stage of a Pipeline), unstable, fixed,
  aborted, and input pending, sent within seconds even when the device cannot reach Jenkins (no VPN needed on the
  phone).
- **A stable API** for the stages and pending inputs of Pipeline builds, computed from the flow graph: the same
  whatever display plugins (Stage View, Graph View) are installed.
- **SonarQube analyses of the builds**, found in their logs, so that the app links each job to its SonarQube projects
  whatever the way the analysis is run (Maven `sonar:sonar`, Gradle, SonarScanner CLI…), with or without the SonarQube
  Scanner plugin. The plugin never contacts SonarQube and holds no SonarQube credentials.
- **Dependency-Track uploads of the builds**, so that the app links each job to the Dependency-Track project it sends
  its BOM to. The Dependency-Track plugin does not export them in the API of the builds. The plugin never contacts
  Dependency-Track and holds no Dependency-Track key.

No required plugin dependency: the Pipeline features need `workflow-job` (and `pipeline-input-step` for inputs), the
Dependency-Track uploads need `dependency-track` (3.0 or later), and they are off without them.

## How push works

Each device registers with the plugin, using the credentials of its Jenkins user: APNs device token, an AES-256 key
generated on the device, and an access token issued by the relay. For each event, the plugin encrypts the event with
the key of each subscribed device (AES-GCM) and posts it to the **APNs signing relay** of the app, which signs the
request with the APNs key of the app and forwards it to Apple. The relay sees device tokens and encrypted content
only; the notification service extension of the app decrypts the event on the device.

The plugin never holds an APNs key: it cannot send anything to a device that did not register with it, and the relay
access token only lets it notify that device.

## SonarQube analyses

Every SonarQube scanner ends an analysis with two lines, whatever its prefix:

```
ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=com.example:app
More about the report processing at https://sonar.example.com/api/ce/task?id=AXyz
```

The logs of freestyle, Maven and multi-configuration builds are read as they are written, on the controller, with a
substring search per line; the log itself is left unchanged. Pipeline builds are read when they complete, from the
last 64 KB of the log of each step (a scanner prints both lines at the end of its step). The analyses are kept with
the build, and the last analysis of each project of each job in
`JENKINS_HOME/io.jenkins.plugins.bouteiller.sonar.SonarIndex.xml`, which follows the renaming and deletion of jobs.

## Dependency-Track uploads

When a build of any kind completes, the plugin reads what the `dependencyTrackPublisher` step of the Dependency-Track
plugin left:

- in **synchronous** mode, its action on the build: UUID, name and version of the project;
- in both modes, the last 512 KB of the log, in English or German, for the address of the API and, in **asynchronous**
  mode, the UUID of the project when the job designates it by UUID:

```
[DependencyTrack] Publishing artifact "bom.json" to Dependency-Track - https://dtrack-api.example.com
[DependencyTrack] The artifact was successfully published. You may now navigate to https://dtrack.example.com/projects/1f2… to view the results.
```

An asynchronous upload to a project designated by name and version tells nothing about the project: the app links
such a job by hand. The last upload of each project of each job is kept in
`JENKINS_HOME/io.jenkins.plugins.bouteiller.dependencytrack.DependencyTrackIndex.xml`, which follows the renaming and
deletion of jobs.

## Configuration

*Manage Jenkins › System › Bouteiller*: turn push notifications on or off, the search of SonarQube analyses, and the
record of Dependency-Track uploads; under *Advanced*, the relay URL (default
`https://bouteiller-relay.mannocci.fr`), the use of the Jenkins HTTP proxy, and a *Test the relay* button.

*Manage Jenkins › Bouteiller devices*: registered devices per user, with revocation.

A user only receives events of jobs they can read. Registrations are stored in
`JENKINS_HOME/io.jenkins.plugins.bouteiller.RegistrationStore.xml`, tokens and keys encrypted with Jenkins secrets.

## REST API

Standard Jenkins authentication (user name and API token), prefix `/bouteiller/api/v1`.

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/info` | Plugin version, API version and features |
| `PUT` | `/registrations/{id}` | Create or update the registration of a device of the current user |
| `GET` | `/registrations/{id}` | State of the registration (`active`, `expired`) |
| `DELETE` | `/registrations/{id}` | Unregister |
| `GET` / `PUT` | `/registrations/{id}/subscriptions` | Read / replace the subscriptions |
| `POST` | `/registrations/{id}/test` | Send a test notification now |
| `GET` | `/job/{path}/{n}/stages` | Stages and parallel branches of a Pipeline build, with status, timing and agent |
| `GET` | `/job/{path}/{n}/inputs` | Pending inputs of a Pipeline build, with their parameters |
| `GET` | `/job/{path}/{n}/sonar` | SonarQube analyses of a build: server, project key, branch or pull request, task |
| `GET` | `/sonar/analyses` | Last analysis of each SonarQube project of each job the user can read |
| `GET` | `/dependency-track/uploads` | Last upload of each Dependency-Track project of each job the user can read: API and interface addresses, UUID, name and version of the project, mode, build |

`{path}` is the path of the job as in the URLs of Jenkins (`job/folder/job/name`).

## Build

```sh
mvn verify          # build, tests, SpotBugs; produces target/bouteiller.hpi
mvn hpi:run         # local Jenkins on http://localhost:8080/jenkins/ with the plugin
```

Requires Java 21 or later and Maven 3.9 or later.

## Contributing

Issues and pull requests are welcome on GitHub. The iOS app and the relay are not open source; the API of the plugin
and the format of the events are part of this repository.

## License

MIT, see [LICENSE](LICENSE).
