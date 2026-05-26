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
