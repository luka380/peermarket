# PeerMarket

Decentralized peer-to-peer marketplace with sharded groups, a fair mutex per
resource, simulated latency and a Compose desktop inspector.

## Modules

| Module | Purpose |
|---|---|
| `shared/`     | Wire protocol, UUIDv7 IDs, Lamport clock, common models. Used by both `server` and `desktopApp`. |
| `server/`     | The node executable. Each running JVM = one node in the network. |
| `desktopApp/` | Compose Multiplatform desktop inspector. Attaches to **one** node at a time via that node's `/control` WebSocket; the cluster never depends on it. |

```
.
├── shared/      common protocol, IDs, Lamport clock
├── server/      node implementation (transport, shards, mutex, failure, …)
├── desktopApp/  Compose desktop inspector (MVI: Intent/Action/Event/Reducer/SideEffect)
└── docker/      12-node compose cluster + per-container IPs
```

## Running a quick two-node cluster + the GUI

Open four terminals at the repo root.

**Terminal 1 — bootstrap server**

```bash
./gradlew :server:run --args="--bootstrap 7000"
```

**Terminal 2 — node A**

```bash
cat > node-a.env <<'EOF'
LISTEN_PORT=7101
CONTROL_PORT=7901
BOOTSTRAP_HOST=127.0.0.1
BOOTSTRAP_PORT=7000
EOF
./gradlew :server:run --args="node-a.env"
```

**Terminal 3 — node B**

```bash
cat > node-b.env <<'EOF'
LISTEN_PORT=7102
CONTROL_PORT=7902
BOOTSTRAP_HOST=127.0.0.1
BOOTSTRAP_PORT=7000
EOF
./gradlew :server:run --args="node-b.env"
```

**Terminal 4 — desktop inspector**

```bash
./gradlew :desktopApp:run
```

In the GUI, type `127.0.0.1` and `7901` then click **Attach** — you'll
land on node A. The graph panel shows A and B as bubbles connected by
an edge. The log panel scrolls the standardized tags.

## Twelve-node Docker Compose cluster

Each container takes its own IP on `10.55.0.0/24` so mDNS multicast
works on Linux hosts (macOS Docker Desktop degrades to bootstrap-only —
the system handles that transparently).

```bash
docker compose -f docker/docker-compose.yml up --build
```

Tail a single node:

```bash
docker logs -f peermarket-node-01-1
```

See [`docker/README.md`](docker/README.md) for tear-down and the
macvlan-driver alternative.

## End-to-end smoke walkthrough

Use the GUI attached to node A unless otherwise noted.

### 1. Topology and `[SYS-NEIGHBORS]`

- Start the bootstrap + 2 nodes (or the 12-node compose cluster).
- Each node terminal prints `[SYS-NEIGHBORS] my_id:… neighbors:…`.
- The graph panel in the GUI mirrors this view.

### 2. `list_item` and `[MARKET-LIST]`

- In the GUI's **list_item** form: name = `Brz Telefon`, qty = `3`. Click **Publish**.
- Watch the log panel for `[MARKET-LIST] item_id:… name:"Brz Telefon" qty:3`.

### 3. `search` and `[MARKET-SEARCH-RESULT]`

- **Detach** from node A, **Attach** to node B (`127.0.0.1:7902`).
- In the **search** form: `Telefon`. Click **Search**.
- The log panel shows `[MARKET-SEARCH-RESULT] item_id:… name:"Brz Telefon" qty:3 owner_id:…` — proving the item published on A is reachable from B.

### 4. `subscribe` and `[MARKET-NOTIFICATION]`

- From node B's GUI: subscribe to A (host `127.0.0.1`, port `7102`).
- Switch back to node A's GUI and publish another item.
- Node B's terminal prints `[MARKET-NOTIFICATION] node:… posted item_id:…`.

### 5. Mutex + `buy` and `[MUTEX-*]` / `[MARKET-BUY-*]`

- Open node A's terminal. Note the `item_id` from a `[MARKET-LIST]` line.
- Attach two GUIs to two different nodes (e.g., A and B). Each fires `buy <item_id> 2` (use a third node if you want a third concurrent buyer).
- The buyer terminals show `[MUTEX-REQUEST]`, then `[MUTEX-ACQUIRED]`, then exactly one `[MARKET-BUY-SUCCESS]` and the others `[MARKET-BUY-FAIL] reason:OUT_OF_STOCK`, all between their own `[MUTEX-ACQUIRED]` and `[MUTEX-RELEASED]`.
- The item's stock never goes negative. This is enforced by `PerItemLockState` (Ricart‑Agrawala) and verified by `ConcurrentBuyIT`.

### 6. Failure detection + backup takeover

- With node A holding subscribers and primary items, kill it: in the GUI attached to a sibling, select A and press **Kill selected node** (or run `kill -9` on the A process).
- The surviving terminals print `[SYS-WEAK-FAIL] node:A`, then (after witness confirmation and the strong-fail window) `[SYS-STRONG-FAIL] node:A`, then `[SYS-BACKUP-TAKEOVER] node:A item_ids:…`.
- Run another `search` from any survivor — the items previously owned by A are still returned.

### 7. Simulated latency

- In the GUI, tap a node bubble to select it; a slider appears with the simulated latency for the edge to that peer.
- Drag the slider; the value is pushed to the attached node via `SET_SIMULATED_LATENCY` and applied to the next outbound frame to that peer.
- Watch the log panel for new gossip / heartbeat round trips with the new delay.

## Tests

```bash
./gradlew :server:test :shared:jvmTest --no-daemon
```

Covers:

- Format pinning for every `[…]` tag (`MarketLoggerTest`).
- Sharding (`ShardOfTest`, `ShardMembershipStoreTest`, `InitialAssignmentTest`, `ItemStoreTest`, `ReplicationTest`, `ReadRepairTest`).
- Real-socket integration tests (`LinkManagerIT`, `BootstrapIT`, `RingFormationIT`, `ShardManagerIT`, `MarketEndToEndIT`).
- Failure pipeline (`FailureDetectorTest`, `MembershipUpdaterTest`, `TakeoverEmitterTest`, `RecruiterTest`, `FailureEndToEndIT`).
- Mutex correctness (`LockResponderTest`, `BuyOriginatorTest`, `ConcurrentBuyIT` — proves stock never goes negative under concurrent buys).
