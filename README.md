# PeerMarket

A marketplace without a server. Every program that takes part is a node, and the nodes store the listings, sell them, and
keep the market alive among themselves. Any two of them can be killed at the same moment without a listing being lost, and
nothing is ever sold twice, even if messages are lost or the network falls apart.

It began as a university assignment on concurrent and distributed systems and was later completed and corrected.

![The desktop app with the ring of nodes, the attached node and the market](docs/screenshots/light.png)

| Dark | A node has just crashed |
|---|---|
| ![The same window in dark colours](docs/screenshots/dark.png) | ![The crashed node is marked as suspected](docs/screenshots/failure.png) |

## What it can do

- list items, search the whole network by a part of the name, buy, and subscribe to the new listings of a seller
- five copies of every listing, which move by themselves when nodes come, go or die
- a fair queue for each item: whoever asks first buys first, also when somebody in the queue dies
- detection of dead nodes in two phases, confirmed by another node, and takeover of what they were selling
- messages travel through a self-organising ring: 256 nodes need 4.3 hops on average, with 17 neighbours each
- a desktop app to watch and control a running network. The network does not need it

```mermaid
flowchart LR
    subgraph ring[Network of equal nodes]
        A((node)) --- B((node)) --- C((node)) --- D((node)) --- E((node)) --- A
        A --- C
        B --- D
    end
    N((newcomer)) -. 1 whom can I ask? .-> S[Bootstrap server]
    N -. 2 joins there .-> C
    P[Desktop app] --> G[Gateway] --> ring
    T[Command line] --> A
```

The bootstrap server only names one node to each newcomer, and hears once a minute from the network that it still exists.
The gateway is needed only for the desktop app, and only if the nodes run in containers.

## Trying it out

You need Docker with Compose, and a shell (on Windows, WSL).

```bash
./demo.sh start
```

builds the images, creates a cluster key in `.env`, and starts a bootstrap server, eight nodes and the gateway. The first
time takes some minutes. Then

```bash
./demo.sh tour
```

shows what the cluster can do: it lists an item, searches for it, lets three nodes compete for it, kills the seller, waits
for the takeover, buys the rest, and starts the ended nodes again. You can repeat it as often as you like. To do it
yourself, at any node:

```bash
docker compose exec node-3 peermarket ctl list_item bike "Red Bike" 5
docker compose exec node-5 peermarket ctl buy bike 2
docker compose logs -f node-5
```

`./demo.sh stop` removes everything again. If you only end the containers (`docker compose down`), the next
`./demo.sh start` begins with a new, empty market.

### The desktop app

With Java 21 installed, `./gradlew :desktopApp:run` opens the app. Choose *Docker gateway* and *Connect* for the demo
cluster, or *Single node* and the control address of any node. It finds the others by itself. Click a node in the ring to
attach to it. All commands are then carried out by that node. Linux needs the package `libegl1`.

### Without Docker

With Java 21 installed, build the program once:

```bash
./gradlew :server:installDist
cp node.env.example node.env
```

Then start a bootstrap server and as many nodes as you like, each in its own terminal in this folder. The first line makes
`peermarket` known to a terminal, so every new one needs it.

```bash
export PATH="$PWD/server/build/install/peermarket/bin:$PATH"
peermarket bootstrap 7000
```

```bash
export PATH="$PWD/server/build/install/peermarket/bin:$PATH"
LISTEN_PORT=7001 CONTROL_PORT=7901 peermarket
```

```bash
export PATH="$PWD/server/build/install/peermarket/bin:$PATH"
LISTEN_PORT=7002 CONTROL_PORT=7902 peermarket
```

A node takes commands from its terminal, from a file (`peermarket node.env --commands file`), from
`peermarket ctl --at 127.0.0.1:7902 <command>`, and from the desktop app. It carries them out one after the other. In its
terminal you can type or pipe in as many as you like. From elsewhere, it refuses more while 1,000 are waiting. `ctl` waits
as long as a command needs, but gives up when the node shows no sign of life for about ten seconds.

**Use `stop` to end a node.** Ctrl+C, `docker stop` and closing the terminal are a crash for the others: they notice after
some seconds and take over. Only `stop` hands everything over first. It also ends commands that are still waiting.

| Command | |
|---|---|
| `list_item <item_id> <name> <quantity>` | offer something. Names with spaces need quotes |
| `search <part of a name>` | find listings in the whole network |
| `buy <item_id> <quantity>` | buy something |
| `subscribe <host:port>`, `unsubscribe <host:port>` | hear about new listings of a node |
| `status` | this node, its neighbours, and what it stores |
| `get [setting]`, `set <setting> <value>` | show or change settings while the node runs |
| `stop` | hand everything over and leave the network |

Nodes print what happens in lines like `[MARKET-BUY-SUCCESS] item_id:bike qty_bought:2 remaining_qty:3`, so scripts can
follow. After `[MARKET-BUY-UNKNOWN]`, the node does not know yet whether the purchase went through. It finds out and prints
the result. `[MUTEX-ABANDONED]` means that nothing was bought, because too few copies could be reached.

## Configuration

A node reads `node.env`, or the file named as its argument. Environment variables with the same names win. It does not
start if a required setting is missing or a value makes no sense.

| Setting | Default | |
|---|---|---|
| `LISTEN_PORT` | required | port for other nodes |
| `BOOTSTRAP_HOST`, `BOOTSTRAP_PORT` | required for `bootstrap` | where to ask for a first contact |
| `DISCOVERY` | `bootstrap` | any of `bootstrap`, `static` and `mdns` (local network), separated by commas |
| `STATIC_PEERS` | required for `static` | nodes to try, as `host:port,host:port` |
| `START_NETWORK` | `false` | `true` starts a new network, unless one of `STATIC_PEERS` or a node found with mDNS is in one. Needed at one node if there is no bootstrap server |
| `NODE_NAME` | `node` | first part of the id |
| `LISTEN_HOST` | `127.0.0.1` | `0.0.0.0` for other machines |
| `ADVERTISE_HOST` | found out | address under which others reach this node |
| `CLUSTER_KEY` | none | the same secret, of at least 16 characters, at every node |
| `CONTROL_HOST`, `CONTROL_PORT` | `127.0.0.1`, `7901` | for the desktop app and `ctl`. Port `0` switches it off |
| `REPLICAS` | `5` | copies of every listing, the same at every node |
| `WEAK_FAIL_MS`, `STRONG_FAIL_MS` | `4000`, `10000` | silence until a node is suspected, and given up |
| `SLOW_LINK_MS` | `500` | round trip above which a link is avoided |
| `LATENCY_SIMULATE` | `true` | delays every message, for realistic tests on one machine |
| `LATENCY_MIN_MS`, `LATENCY_MAX_MS`, `LATENCY_JITTER_MS` | `20`, `80`, `20` | how much |

The demo cluster reads `CLUSTER_KEY` (required) and `GATEWAY_PORT` (`7700`) from `.env`. The gateway itself takes
`GATEWAY_SEEDS` (required, control addresses of some nodes), `GATEWAY_HOST` (`127.0.0.1`) and `GATEWAY_PORT` (`7700`). It
answers only to IP addresses and to names without a dot, because a web page could use any other name to reach it.

## How it works

In short; [docs/design.md](docs/design.md) explains each part and why it is right.

- **Ring.** Nodes are placed on a ring (Chord) and know the nodes near them and some at growing distances. Messages take the
  best known shortcut at every hop.
- **Copies.** Each listing is stored by five nodes that follow from its id. A change counts once three of them have it
  (Paxos). Two majorities always share a node, so no change is overlooked and late messages cannot undo anything.
- **Fair queue.** Buyers of the same item ask each other for permission, ordered by logical time (Ricart-Agrawala). The queue
  provides the order. That nothing is sold twice does not depend on it.
- **Failures.** A node that is silent for 4 s is suspected, and another node is asked to check. After 10 s, and with
  its confirmation, it is given up, its listings get a new owner, and new copies are made.
- **Split network.** A listing can be sold only in the part that has three of its five copies. Afterwards the parts join again.

Measured with simulated networks (`./gradlew :server:measureHops`), 500 random lookups each:

| Nodes | Hops, average / most | Neighbours, average / most | Traffic through the busiest node |
|---:|---:|---:|---:|
| 8 | 1.75 / 3 | 6.5 / 7 | 14.5 % |
| 16 | 2.30 / 4 | 9.3 / 13 | 7.7 % |
| 32 | 2.78 / 5 | 11.5 / 17 | 5.1 % |
| 64 | 3.44 / 6 | 13.3 / 28 | 3.5 % |
| 128 | 3.79 / 7 | 15.4 / 34 | 1.8 % |
| 256 | 4.29 / 7 | 17.3 / 38 | 1.0 % |

Twice as many nodes cost about half a hop and two neighbours more. No node becomes a bottleneck.

## Tests

You need Java 21, and on Linux the package `libegl1`. Nothing opens a window or needs a display.

| Command | |
|---|---|
| `./gradlew build` | formatting, compilation without warnings, and all tests, in about five minutes |
| `./gradlew :server:chaos` | the random test with 200 seeds. `-Pruns=1000 -Pfirst=5000` for others |
| `./gradlew :server:chaos -Pseed=7` | exactly one run again, to look into a failure |
| `./gradlew :server:measureHops` | the table above |

The most important one is the random test. It runs complete clusters in simulated time, in which nodes buy from each other
while others are killed, frozen, stopped and started, and while the network splits and loses, repeats and reorders
messages, or cuts off the bootstrap server. Sometimes the whole network ends and starts again. Then it compares every answer
that any buyer received with a simple model of a market. Other tests kill the
buyer, the seller or a replica before each single message of a purchase, use real sockets, and operate the whole desktop
app. GitHub Actions runs them all, and the demo.

## Code

| Module | |
|---|---|
| `shared` | messages, identifiers and the client for the control connection |
| `server` | a node, the bootstrap server and the `peermarket` command |
| `harness` | the gateway into a cluster in containers |
| `desktopApp` | the desktop app, with Compose |

Written in Kotlin for Java 21, with coroutines, Ktor and Compose.

## Limits

- **Everything is in memory.** When the last nodes stop, the market is gone.
- **Two deaths at once** are survived with five or more nodes, one with three or four. With two nodes, neither can sell
  without the other, nor be sure that it is dead. After deaths, the network needs up to a minute to restore the copies.
- **The first seconds.** The first node is alone with everything until a second one has copies. If it dies before,
  start again.
- **Nodes trust each other.** Whoever knows the cluster key can change everything, and without a key that is everybody who
  can reach a node. With a key, messages cannot be forged, but they are not encrypted. Use a VPN between machines.
- **The control connection has no password.** It accepts only this machine, and should stay that way.
- **Waiting instead of guessing.** Without a majority of its copies, an item cannot be bought, and an unclear purchase stays
  unclear until there is one again.
- **More than two deaths at once** can leave an item without a majority of its copies. It then stays unavailable, and only a
  restart of all nodes helps.
- **Two networks stay two.** They never merge, so the bootstrap server lets nobody start a second one while the first may only
  be cut off. That has two limits. If no known member can be reached, a newcomer has to wait up to ten minutes. If a split
  lasts longer than that, a newcomer on the side of the server starts a second network. And a bootstrap server that is
  restarted without its file (`peermarket bootstrap 7000 contacts`, as in the demo) knows nobody for about a minute.
- **Size.** A shard holds at most 2,000 listings, so the market about 100,000. A search shows at most 500 per node.
- After a split, a listing that was taken over stays with its new owner, even if the old one returns.
- There is no money in it: buying lowers a number.

## Author

Luka Savic. The assignment came from a course on concurrent and distributed systems. The ideas are from the papers on Chord
(Stoica et al.), Paxos (Lamport), CASPaxos (Rystsov), and mutual exclusion (Ricart and Agrawala).
