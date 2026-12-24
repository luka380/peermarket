# How PeerMarket works, and why it is right

This describes the ideas. The details are in the code, at the places named in brackets, all below
`server/src/main/kotlin/io/github/luka380/peermarket/node/`.

## What may go wrong

Messages may be delayed, lost, repeated, and may overtake each other. Nodes may stop at any moment and never come back,
or stand still for a while and then go on as if nothing had happened. The network may fall apart into parts that cannot
reach each other. Nodes do not lie: whoever is let in is trusted.

Under all of this the following must always hold:

- **Nothing is sold twice, and no sale is lost.** Stock never becomes negative, and every confirmed sale counts once.
- **No answer is wrong.** If a node cannot know whether a purchase went through, it says so.

And as long as a majority of the copies of a listing can talk to each other:

- everybody who wants to buy it gets a turn, in the order of the requests,
- it can be found and bought, also when its seller is dead.

## The ring `topology/`

Every node has a position on a ring of 2^64 places, the hash of its id. It keeps links to the two nodes after it, the
one before it, and to the nodes 1/2, 1/4, 1/8, ... of the ring away (Chord). Links are WebSocket connections and are used
in both directions. A message is passed to the neighbour that is closest before its destination, which at least halves
the remaining distance with every hop. So links and hops both grow with the logarithm of the number of nodes.

Nobody organises the ring. In every round, a node exchanges what it knows with its neighbours and then moves its links to
the best nodes it has heard of. Newcomers, failures and the reunion of a split network are all handled by this one
mechanism. Nodes that were given up are tried again now and then for an hour, because perhaps only the network was split.

Links with a round trip above a limit are avoided if another neighbour is also closer to the destination. A link on which
nothing arrives although the neighbour is alive has been given up by the other side, and is closed.

### The way in `discovery/`

The bootstrap server names one random member to a newcomer and is not needed for anything else. Every node registers there
once. After that, one random living member is named per minute. The node that is responsible for the start of the ring
begins with this. If it does not use the bootstrap server (`DISCOVERY`), it passes the task on along the ring, to the first
node that does. This is about one line per minute for the whole network, no matter how large it is, and it is enough for a
server that was cut off or has lost its memory to find the network again.

The difficult question is when a newcomer may start a new network. Two networks could not be merged, so it should not
happen while another one exists. A newcomer that cannot reach a member reports it, and the server looks for itself:

- *Certainly no member*: the port is closed, or a process answers that is in no network. This is what is found when all
  nodes have ended and start again at the same addresses. The contact is removed. When none is left, the newcomer that asks
  starts the network, and the others wait for it.
- *No answer*: the node may be dead, or cut off. It stays, and newcomers have to wait. Only after ten minutes without any
  sign of life from the network it is assumed to have ended.

## Where listings are `shard/`

There are 64 shards. The hash of its id decides in which one a listing is. The group of a shard are the five nodes that
follow its position on the ring, and each of them has a copy. So every node carries its share, and everybody can work out
whom to ask. The seller is the *owner* of a listing, which is only a name in it: it does not have to have a copy.

## Changing a listing `ListingRegister`, `Replica`

All that matters rests on this part. A listing changes in two steps, which is Paxos without a log (CASPaxos):

1. **Prepare.** The node asks the group with a new number, larger than all it has seen. Each member answers with its copy
   and promises to refuse everything with a smaller number from now on. A majority has to answer.
2. **Accept.** The node takes the newest of these copies, works out the change, and sends the result with its number. When
   a majority has stored it, the change has happened.

Any two majorities have a member in common. So whoever comes later sees every change that has happened, and whoever is too
late is refused. It makes no difference whether messages come late, twice or not at all, or who dies when.

If the second step was sent but not confirmed by a majority, the change may happen or not. The node then repeats the
purchase. Each purchase carries the time of its request, and the listing remembers it, so a repetition finds the first
attempt and does not buy again. Until there is certainty, the node prints `[MARKET-BUY-UNKNOWN]` and stays in the critical
section. The result follows when it is known.

A member that has missed a change gets it from the others, who compare their copies all the time. If a promise forbids
it to take over an older value, it does not cheat, but writes the current value again with a new number.

## Moving a shard `GroupKeeper`, `GroupPlan`

When nodes come and go, other nodes should have the copies. Two groups that both think they are responsible would sell
twice. So the move has three steps:

1. The old group agrees on the next one, with the same two steps as above. There can be only one next group.
2. A majority of the old group is *sealed*: it accepts nothing any more. Together, the sealed members know all that has
   ever happened, and nothing more can happen in the old group.
3. The new group gets this state and works as soon as a majority of it has it.

Every step can be repeated and finished by any member of the old group. Those who stay are always a majority of the next
group, so it survives even if all its new members die at once. A group becomes smaller only if that lets it survive more
deaths, because four members need three votes, just like five. Otherwise dead members keep their place until somebody can
take it. A node that stops gives up only its own.

Numbers begin with the number of the group. A message from the time of an old group can therefore do no harm later.

## Taking turns `mutex/`

Before buying, a node takes part in Ricart-Agrawala: it asks all competitors for permission, and those who wait with an
earlier request answer only after their own turn. Requests are ordered by Lamport time, then by id, so the order is
the same for everybody and nobody waits forever.

Who the competitors are, a buyer learns from the group of the listing: every buyer announces itself to a majority of it,
and again every second. Two buyers always have a member in common, which names them to each other. A buyer that dies is
no longer announced. After the strong failure limit, it is not waited for any more, and because the others ask only once a
second, the next buyer has its turn one or two seconds later. When a shard moves meanwhile, its new members are told how
long each buyer has been silent.

A node that stood still for a long time may believe that it still has its turn when it no longer has. No mutex can prevent
that. This is why the mutex here only gives the *order*, and the numbers above give the safety. The random test runs one
third of its seeds with a mutex that does not work, to show this.

## Failure detection `failure/`

Nodes send a sign of life about every second to their neighbours and to those with whom they share shards.

1. After 4 s of silence, a node is **suspected**. It is avoided, but nothing else happens. Another healthy node is
   asked, and tries to reach the suspect itself.
2. After 10 s of silence, it is **given up**, but only if the other node has confirmed it within the last seconds.

If a node notices that it was asleep itself, it does not blame the others for the silence. A node that is given up by
mistake loses nothing: when it is heard again, it is a normal member. Its old copies belong to an old group, which can
decide nothing, and are thrown away. A process that is restarted always gets a new id, because it has forgotten its
promises.

After the strong limit, the first living member of the group becomes the owner of the dead node's listings, with an
ordinary change, so there is never more than one. The other members then find a new node for the missing copy.

A node that is told to `stop` first gives its shards to others, and then asks the first member of each group to become
the owner of its listings, up to 50 at once. The answer names those for which this is certain, and the rest are asked for
again. What cannot be handed over within a minute is left to the others, and the node says so.

A request is repeated every second until there is an answer. The receiver works on it only once: a repetition that
arrives meanwhile is ignored, and one that arrives later finds that everything is done.

## When the network splits

For each listing, only the part with a majority of its group goes on. The other part cannot sell it, and says so
(`[MUTEX-ABANDONED] ... reason:NO_MAJORITY`): being unable to sell is better than selling twice. Different listings can
be available in different parts. If a listing's copies are split so that no part has a majority, nobody can buy it until
the parts are together again. Then they find each other, the ring closes, and copies that have missed something catch up.

## Searching and subscribing `market/`

A name does not tell in which shard a listing is. So `search` asks the groups of all shards and waits for a majority of
each. It cannot miss a confirmed listing, and never shows more stock than was left before the search. It ends with the
number of shards for which there was no majority. The stock may already include a purchase that is still being confirmed.

A seller numbers its new listings. Subscribers renew their subscription every five seconds and say up to which
number they know them. So every message may be lost, and each listing is still announced exactly once. A seller
remembers its newest 1,000 listings; whoever was away for more than that is told how many are missing. The subscription
belongs to an address and goes on when the seller is restarted there.

## Input from outside `transport/`, `Validation.kt`

Every connection begins with a handshake. With a `CLUSTER_KEY`, both sides prove that they know it without sending it, and
every later message carries a code made from the key, the direction and its number, so it cannot be forged, changed or
repeated. Nothing is encrypted.

Messages have a maximal length. Unknown types and fields, and values that make no sense, are refused before anything
is done with them, and after ten such messages the connection is closed. A neighbour that is too slow loses messages
instead of filling up memory. The control connection listens on this machine only, and refuses web pages.

## How it is tested

The logic of a node knows no sockets, threads or clocks (`NodeRuntime`, `Network`). The tests run many complete
nodes in one thread with a simulated network and simulated time, where everything random comes from one seed. A minute of
cluster time takes a fraction of a second, and every failure can be repeated exactly.

`ChaosTest` lets a cluster buy and sell while nodes are killed (up to two at once, best of all those with copies of the
same listing, or exactly while they send a change), stop, join and freeze, while the network splits and loses,
repeats and delays messages. Afterwards it reads everything that every node has printed and looks for an order in which
a market with a single number for the stock would have given the same answers (linearizability). It also demands that
all copies are equal, all listings have a living owner and five copies, no purchase is still open, every takeover was
announced once, and a newcomer finds the network. Some runs begin with a seller of many listings that leaves again. In some, all
nodes end and start again at the same addresses. The bootstrap server may be on any side of a split.

To check the test itself, the program was damaged on purpose. The random test noticed each of these: counting a
change as done after one answer instead of a majority, buying again after a lost answer, reporting an unknown result as a
failure, ignoring a promise, not sealing the old group, and sealing only one member of it. Ignoring the number of the group
is caught by `ReplicaTest` only, because the right moment is too rare.

What a simulation cannot see, such as threads and real connections, is covered by tests with real sockets.
