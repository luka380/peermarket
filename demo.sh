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
    result=0
    output=$(docker compose exec -T "node-$node" peermarket ctl "$@") || result=$?
    echo "$output" | sed 's/^/    /'
    [ "$result" -eq 0 ] || fail "This command has failed."
}

# Ends the tour unless the last command has printed this.
expect() { echo "$output" | grep -qF "$1" || fail "Expected: $1"; }

fail() {
    echo "$*" >&2
    exit 1
}

say() { printf '\n== %s\n' "$*"; }

# Waits until the nodes have printed a line: wait_for <seconds> <pattern> [options and nodes for "docker compose logs"]
wait_for() {
    seconds=$1
    pattern=$2
    shift 2
    until docker compose logs --no-log-prefix "$@" | grep "$pattern" >/dev/null; do
        seconds=$((seconds - 1))
        [ "$seconds" -gt 0 ] || return 1
        sleep 1
    done
}

up() {
    docker compose up --wait "$@" ||
        fail "Some nodes have not joined. Look at: docker compose logs. Or begin again with ./demo.sh stop"
}

start() {
    if [ ! -f .env ]; then
        sed "s/^CLUSTER_KEY=.*/CLUSTER_KEY=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')/" .env.example >.env
        echo "Wrote .env with a new cluster key."
    fi
    up --build
    echo "The cluster is running. Next: ./demo.sh tour, or connect the desktop app to $(docker compose port gateway 7700)."
}

tour() {
    # Nodes that have ended since the last time come back.
    up 2>/dev/null
    # Every tour sells its own bikes, so it can be repeated.
    bike=tour-$(date +%H%M%S)

    say "Everything below goes through the network: each command runs at another node."
    at 6 subscribe node-1:7001
    at 1 list_item "$bike" "Touring Bike" 5
    expect "[MARKET-LIST] item_id:$bike"
    at 4 search touring
    expect "item_id:$bike name:\"Touring Bike\" qty:5"
    wait_for 15 "NOTIFICATION.*$bike" node-6 || fail "node-6 was not told about the new listing."
    echo "node-6 has printed meanwhile:"
    docker compose logs --no-log-prefix node-6 | grep "NOTIFICATION.*$bike" | sed 's/^/    /'

    say "Three nodes want two bikes each at the same moment, but there are only five."
    results=$(mktemp -d)
    for node in 2 3 5; do at "$node" buy "$bike" 2 >"$results/$node" & done
    wait
    cat "$results"/*
    sold=$(cat "$results"/* | grep -c BUY-SUCCESS || true)
    rm -r "$results"
    [ "$sold" -eq 2 ] || fail "Exactly two of them should have been successful."

    say "The seller's process is killed. Others notice after 4 s, confirm it after 10 s, and take over."
    since=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    docker compose kill node-1
    wait_for 60 "BACKUP-TAKEOVER.*$bike" --since "$since" || fail "Nobody has taken over within a minute."
    docker compose logs --since "$since" | grep -E "WEAK-FAIL|STRONG-FAIL|TAKEOVER.*$bike" | sort | uniq

    say "Nothing is lost, and the last bike can still be bought."
    at 7 search touring
    at 7 buy "$bike" 1
    expect "[MARKET-BUY-SUCCESS] item_id:$bike qty_bought:1 remaining_qty:0"

    say "node-8 leaves in an orderly way. Nobody has to notice a failure."
    at 8 stop
    at 2 search touring
    expect "item_id:$bike name:\"Touring Bike\" qty:0"

    # The process ends a moment after it has answered.
    while docker compose ps --status running --services | grep -qx node-8; do sleep 1; done
    say "Both nodes start again and find the network by themselves."
    up 2>/dev/null
    at 1 search touring
    expect "item_id:$bike name:\"Touring Bike\" qty:0"
    say "Done. The cluster is still running, so you can go on yourself, or stop it with: ./demo.sh stop"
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
