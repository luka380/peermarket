package io.github.luka380.peermarket.node.discovery

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Contact(val host: String, val port: Int)

/** One line of JSON per connection: a request, and one line with the answer. */
@Serializable
sealed interface BootstrapRequest

/** The newcomer [self] asks for one member. [failed] are the ones it was sent to before and could not join. */
@Serializable
@SerialName("JOIN")
data class Join(val self: Contact, val failed: List<Contact> = emptyList()) : BootstrapRequest

/** Names a member of [network] to which newcomers may be sent. */
@Serializable
@SerialName("REGISTER")
data class Register(val contact: Contact, val network: String) : BootstrapRequest

/** A member leaves in an orderly way. */
@Serializable
@SerialName("UNREGISTER")
data class Unregister(val contact: Contact) : BootstrapRequest

@Serializable
sealed interface BootstrapReply

@Serializable
@SerialName("CONTACT")
data class Referral(val contact: Contact) : BootstrapReply

/** There is no network yet. The one who gets this answer starts it. */
@Serializable
@SerialName("START")
data object StartNetwork : BootstrapReply

/** Another node is just starting the network. */
@Serializable
@SerialName("WAIT")
data object Wait : BootstrapReply

/** There is a network, but none of the [known] members answers. They may only be cut off, so there is no new one yet. */
@Serializable
@SerialName("UNREACHABLE")
data class Unreachable(val known: Int) : BootstrapReply

@Serializable
@SerialName("REGISTERED")
data object Registered : BootstrapReply

/** The server introduces newcomers to another network, which still exists. */
@Serializable
@SerialName("OTHER_NETWORK")
data object OtherNetwork : BootstrapReply

internal val bootstrapJson = Json
