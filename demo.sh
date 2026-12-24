#!/bin/sh
# A demo cluster in Docker: ./demo.sh start | tour | stop
set -eu
cd "$(dirname "$0")"

at() { # Runs a command at a node: at 3 search bike
    node=$1
    shift
    printf 'node-%s>' "$node"
    for word; do case $word in *' '*) printf ' "%s"' "$word" ;; *) printf ' %s' "$word" ;; esac; done
    echo
    docker compose exec -T "node-$node" peermarket ctl "$@" | sed 's/^/    /'
}

say() { printf '\n== %s\n' "$*"; }

start() {
    if [ ! -f .env ]; then
        sed "s/^CLUSTER_KEY=.*/CLUSTER_KEY=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')/" .env.example >.env
        echo "Wrote .env with a new cluster key."
    fi
    docker compose up --build --wait
    echo "The cluster is running. Next: ./demo.sh tour, or connect the desktop app to 127.0.0.1:7700."
}

tour() {
    say "Everything below goes through the network: each command runs at another node."
    at 6 subscribe node-1:7001
    at 1 list_item bike "Red Bike" 5
    at 4 search bike
    echo "node-6 has printed meanwhile:"
    docker compose logs --no-log-prefix node-6 | grep NOTIFICATION | tail -n 1 | sed 's/^/    /'

    say "Three nodes want two bikes each at the same moment, but there are only five."
    results=$(mktemp -d)
    for node in 2 3 5; do at "$node" buy bike 2 >"$results/$node" & done
    wait
    cat "$results"/*
    rm -r "$results"

    say "The seller's process is killed. Others notice after 4 s, confirm it after 10 s, and take over."
    since=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    docker compose kill node-1
    tries=0
    until docker compose logs --no-log-prefix --since "$since" | grep -q 'BACKUP-TAKEOVER.*bike'; do
        tries=$((tries + 1))
        if [ "$tries" -gt 60 ]; then
            echo "Nobody has taken over within a minute, which is a mistake in the program." >&2
            exit 1
        fi
        sleep 1
    done
    docker compose logs --since "$since" | grep -E 'WEAK-FAIL|STRONG-FAIL|TAKEOVER' | sort | uniq

    say "Nothing is lost, and the last bike can still be bought."
    at 7 search bike
    at 7 buy bike 1

    say "node-8 leaves in an orderly way. Nobody has to notice a failure."
    at 8 stop
    at 2 search bike
    say "Done. Start the two nodes again with: docker compose up --wait"
}

case ${1:-} in
start) start ;;
tour) tour ;;
stop) docker compose down --volumes ;;
*)
    echo "usage: ./demo.sh start | tour | stop" >&2
    exit 2
    ;;
esac
