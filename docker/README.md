# PeerMarket — Docker Compose cluster

Twelve-node cluster on a single host. Each container has its own IP on
a user-defined bridge network (`10.55.0.0/24`); the bootstrap server is
at `10.55.0.10`, nodes are at `10.55.0.21..32`.

## Run

```bash
# from repo root
docker compose -f docker/docker-compose.yml up --build
```

Tail one node:

```bash
docker logs -f peermarket-node-01-1
```

Expect every node to eventually print `[SYS-NEIGHBORS]`. Bootstrap exits
all peer conversations after the first hand-off .

## Why a user-defined bridge?

Default bridge networks don't forward multicast reliably, so mDNS
(`_peermarket._tcp.local.`) would not see other containers. The custom
bridge here turns on `enable_icc=true`, which permits container-to-
container traffic including multicast on Linux hosts. On macOS Docker
Desktop multicast across the bridge is platform-limited; the system
falls back to the bootstrap path automatically.

## macvlan alternative (Linux only)

If you want each container to take a real IP on your host's LAN with
full L2 multicast (and don't mind exposing the cluster to the LAN),
swap the `networks:` block for a `macvlan` driver pointing at your
host's iface. Out of scope here.

## Tear down

```bash
docker compose -f docker/docker-compose.yml down --remove-orphans
```
