# Flashlight probe client API suite

The integration tests of the probe client API: the mediator and the listeners of a client, the probe families
served to them, and the monitoring levels that switch them on and off. The tests run inside the server (the
deployed archive) and read and change the monitoring settings from the client side: through the REST interface of
the admin listener on Payara Server, through the `/admin` servlet of the archive on Payara Micro.

The module is a normal module of the samples build (`appserver/tests/payara-samples`). It has its own
distribution only through the samples parent, no own domain, no own ports and no own password.

## The three runs

| Run | Command | Server | Tests | Use it when |
|---|---|---|---|---|
| Standard samples run | `mvn -f appserver/tests/payara-samples/pom.xml -pl samples/probe-client-api verify` | Parent's managed domain1 (profile `payara-server-managed`, default) | All except `ProbeClientApiAColdStartIT` (category `FullProbeSuite`) | Every change to the module or to the probe code; the default check of the samples. |
| Server-managed full run | `mvn -f appserver/tests/payara-samples/pom.xml -pl samples/probe-client-api verify -Pprobe-payara-server-managed` | Parent's managed domain1 | All, including `ProbeClientApiAColdStartIT` | Before a merge that touches the registration, the cold start or the providers. |
| Micro remote full run | `appserver/tests/payara-samples/samples/probe-client-api/scripts/run-micro-suite.sh <http-port>` | One Payara Micro, started and stopped by the script | All, including `ProbeClientApiAColdStartIT` | Before a merge that touches the Micro path (no admin listener, `/admin` servlet). |

The standard run uses the same profile as the other samples: `payara-server-remote` runs the standard set against a
domain that is already running.

### Why the cold start is in the full runs only

`ProbeClientApiAColdStartIT` needs a server whose probe providers have not been processed yet. The standard run
does not start from such a server, so the test is excluded there by its category `FullProbeSuite`
(`excludedGroups` in the pom). The full profiles include it. `FullProbeSuite` contains only that class; add a test
to it only after a failing standard run shows that the test needs a cold server.

### Server-managed and remote runs: reuseForks

The managed connector (4.0.alpha4) builds a wrong stop command from the second stop on in the same JVM, which
leaves the server running. The pom therefore forks one JVM per test class (`reuseForks=false`) for every profile.

## Server credentials and ports

The tests use the parent's domain1 as the built distribution creates it: admin listener on port 4848, HTTP on
8080, and the admin user `admin` with no password. The admin REST interface accepts that user with an empty password
(checked: `POST /management/domain/set` answers `SUCCESS` both without credentials and with `admin:`), and the
client code sends `admin:` with an empty password. The managed run and the remote run therefore need ports 4848
and 8080 to be free (the managed connector refuses to start over a running server) or a remote server on them.

Run the commands from the repository root. The managed run takes the payara home from the samples parent
(`appserver/tests/payara-samples/target/payara7`), so the distribution must be unpacked there before a
`-pl samples/probe-client-api` run; the parent's build does that for a full run of the parent. The distribution zip
must be in the local repository: build it with the standard route (`mvn install -PQuickBuild -DskipTests` from the
repository root, with JDK 21, or `mvn install` in `appserver/distributions/payara`).

## Payara Micro remote run

`scripts/run-micro-suite.sh <http-port>` starts a Micro without an agent, on `<http-port>` and in a data grid of its
own (a cluster name made unique for the run, its own Hazelcast start port on 127.0.0.1, `--interfaces 127.0.0.1`,
no `--nocluster`), so that it does not join the data grid of another Micro or server on the machine. It deploys
the deployer war, runs `mvn verify -Pprobe-payara-micro-remote,!payara-server-managed -Dpayara.micro.httpPort=<port>`
and stops the Micro by its PID. Arguments after the port go to Maven. The script refuses a port that is already
listening.

The Micro jar is the one of `appserver/extras/payara-micro/payara-micro-distribution/target` (built with
`-PQuickBuild`), otherwise the payara-micro jar of the local repository. The deployer war is
`payara-micro-deployer-3.1.war` of the local repository (`PAYARA_MICRO_DEPLOYER_WAR` overrides it).

The script also checks the Micro log: `LoggedThrowingListener` is reported exactly once, which the isolation test
cannot see from the container. That check runs only for the whole suite.

## Other parent profiles

`payara-micro-managed` and `payara-server-embedded` skip the module's integration tests (`skipITs`) until a run
proves that they work. `mvn -f appserver/tests/payara-samples/pom.xml -Ppayara-micro-managed validate` and the same
with `-Ppayara-server-embedded` still succeed, and so does `install -DskipTests`.

## Base class

Every IT extends `ProbeClientApiITBase`. Its `@AfterClass` resets all module monitoring levels to OFF and sets
`monitoring-enabled` to true (`ProbeClientApiSupport.resetLevelsOverRest`). It runs on the client side, because
Arquillian runs class-level `@AfterClass` methods in the JVM of the test runner, not in the server. On Payara Micro
the reset goes through the admin servlet of the class's archive: every archive is named `probe-admin.war`
(`ProbeClientApiSupport.probeWebArchive`), so the Micro context root is `/probe-admin` and the client knows its URL.
