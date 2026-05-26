# PeerMarket

Decentralized peer-to-peer marketplace with sharded groups, a fair mutex per
resource, simulated latency and a Compose desktop inspector.

## Modules

| Module | Purpose |
|---|---|
| `shared/`     | Wire protocol, UUIDv7 IDs, Lamport clock, common models. Used by both `server` and `desktopApp`. |
| `server/`     | The node executable. Each running JVM = one node in the network. |
| `desktopApp/` | Compose Multiplatform desktop inspector. MVI architecture (Intent / Action / Event / Reducer / SideEffect). Attaches to **one** node at a time via a control WebSocket; the cluster never depends on it. |

```
.
├── shared/
│   └── src/{commonMain,jvmMain}/kotlin/org/example/peermarket/shared/{id,proto,model,time}
├── server/
│   └── src/main/kotlin/org/example/peermarket/node/...
└── desktopApp/
    └── src/main/kotlin/org/example/peermarket/ui/...
```

## Running

```bash
# Node (CLI). Pass the config file path as the first arg; defaults to ./node.conf.
./gradlew :server:run

# Desktop inspector
./gradlew :desktopApp:run
```

The current code is the **module scaffold**; the distributed logic is
implemented in follow-up work.

## Manual smoke test (two nodes)

Three terminals. From the repo root.

**Terminal 1 — bootstrap server**

```bash
./gradlew :server:run --args="--bootstrap 7000"
```

**Terminal 2 — node A**

```bash
# minimal .env for node A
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

Both node terminals will print a `[SYS-NEIGHBORS]` line that includes the other node's UUIDv7 id once the join handshake completes.
