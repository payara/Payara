#!/bin/bash
# Runs the full client API suite against a Payara Micro that this script starts, and stops that Micro afterwards.
# Profile probe-payara-micro-remote; see README.md of the module.
#
# Usage: run-micro-suite.sh <http-port> [extra Maven arguments]
#
# Micro is started without an agent and in a data grid of its own, as
#   java -jar payara-micro.jar --port <http-port> --clustername <unique name> --startport <hz-port> \
#        --clustermode tcpip:127.0.0.1:<hz-port> --interfaces 127.0.0.1 \
#        --contextroot payara-micro-deployer --deploy payara-micro-deployer-3.1.war
# so that it does not join the data grid of another Micro or server on this machine; the Micro log lists only
# this member. The deployer war is what Arquillian (arquillian-payara-micro-remote) deploys the suite archive
# through; the suite archive itself is deployed by Arquillian, not by --deploy. The Micro process is stopped by its
# PID, no other process is touched. A port that is already listening is refused.
#
# Environment (all optional):
#   JAVA_HOME                      the JDK for Micro and Maven
#   PAYARA_MICRO_JAR               default: appserver/extras/payara-micro/payara-micro-distribution/target/payara-micro.jar
#                                  of this checkout, else the payara-micro jar of the local Maven repository
#   PAYARA_MICRO_DEPLOYER_WAR      default: ~/.m2/repository/fish/payara/arquillian/payara-micro-deployer/3.1/payara-micro-deployer-3.1.war
#   MICRO_LOG                      default: <module>/target/micro-suite/micro.log
set -uo pipefail

if [ "$#" -lt 1 ]; then
    echo "Usage: $0 <http-port> [extra Maven arguments]" >&2
    exit 2
fi
port=$1
shift
case "$port" in
    ''|*[!0-9]*) echo "The HTTP port must be a port number, got '$port'" >&2; exit 2 ;;
esac

module=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
repo=$(cd "$module/../../../../.." && pwd)
java=${JAVA_HOME:+$JAVA_HOME/bin/}java
m2=${MAVEN_REPO_LOCAL:-$HOME/.m2/repository}

jar=${PAYARA_MICRO_JAR:-}
if [ -z "$jar" ]; then
    jar="$repo/appserver/extras/payara-micro/payara-micro-distribution/target/payara-micro.jar"
    [ -f "$jar" ] || jar=$(ls "$m2"/fish/payara/extras/payara-micro/*-SNAPSHOT/payara-micro-*-SNAPSHOT.jar 2>/dev/null | tail -n 1)
fi
deployer=${PAYARA_MICRO_DEPLOYER_WAR:-$m2/fish/payara/arquillian/payara-micro-deployer/3.1/payara-micro-deployer-3.1.war}
for f in "$jar" "$deployer"; do
    if [ ! -f "$f" ]; then
        echo "Missing file: '$f'" >&2
        exit 1
    fi
done

listening() {
    (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null
}
if listening "$port"; then
    echo "Port $port is already in use; refusing to start Micro on it" >&2
    exit 1
fi
hz_port=$((port + 100))
while listening "$hz_port" || listening $((hz_port + 1)) || listening $((hz_port + 2)); do
    hz_port=$((hz_port + 1))
done
cluster="probe-client-api-$port-$$"

log=${MICRO_LOG:-$module/target/micro-suite/micro.log}
mkdir -p "$(dirname "$log")"

micro_pid=
cleanup() {
    if [ -n "$micro_pid" ] && kill -0 "$micro_pid" 2>/dev/null; then
        echo "Stopping Micro (pid $micro_pid)"
        kill "$micro_pid" 2>/dev/null
        for _ in $(seq 1 30); do
            kill -0 "$micro_pid" 2>/dev/null || break
            sleep 1
        done
        if kill -0 "$micro_pid" 2>/dev/null; then
            kill -9 "$micro_pid" 2>/dev/null
        fi
        wait "$micro_pid" 2>/dev/null
    fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM

echo "Starting Micro: $java -jar $jar --port $port --clustername $cluster --startport $hz_port --clustermode tcpip:127.0.0.1:$hz_port --interfaces 127.0.0.1 --contextroot payara-micro-deployer --deploy $deployer (log $log)"
"$java" -jar "$jar" --port "$port" --clustername "$cluster" --startport "$hz_port" \
    --clustermode "tcpip:127.0.0.1:$hz_port" --interfaces 127.0.0.1 \
    --contextroot payara-micro-deployer --deploy "$deployer" > "$log" 2>&1 &
micro_pid=$!

for _ in $(seq 1 120); do
    if ! kill -0 "$micro_pid" 2>/dev/null; then
        echo "Micro exited before it listened on $port; see $log" >&2
        micro_pid=
        exit 1
    fi
    if listening "$port" && grep -q "Payara Micro .* ready in" "$log"; then
        break
    fi
    sleep 1
done
if ! listening "$port"; then
    echo "Micro did not listen on $port within 120 seconds; see $log" >&2
    exit 1
fi

mvn -B -f "$module/pom.xml" verify -P 'probe-payara-micro-remote,!payara-server-managed' \
    -Dpayara.micro.httpPort="$port" "$@"
status=$?
echo "Maven finished with exit code $status"

# The log of the server cannot be read from the container on Micro (it logs to its output), so the check that a
# failing listener class is logged once, not once per event (ProbeClientApiIsolationIT,
# failingListenerClassIsLoggedOnceInTheServerLogNotOncePerEvent), is made here, on the log of this Micro. It only
# applies when the whole suite ran: not with -Dit.test or -Dtest among the extra Maven arguments.
if [ "$status" -eq 0 ]; then
    selected=
    for arg in "$@"; do
        case "$arg" in -Dit.test=*|-Dtest=*) selected=1 ;; esac
    done
    if [ -z "$selected" ]; then
        failures=$(grep -c "Probe listener fish.payara.samples.probeclient.logged.LoggedThrowingListener threw" "$log")
        if [ "$failures" -eq 1 ]; then
            echo "Micro log: 1 failure report for LoggedThrowingListener, as expected"
        else
            echo "Micro log $log: $failures failure reports for LoggedThrowingListener, expected exactly 1" >&2
            status=1
        fi
    fi
fi
exit $status
