package io.github.luka380.peermarket.node.discovery

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Contact(val host: String, val port: Int)

/** One line of JSON per connection: a request, and unless it is [Register], one line with the answer. */
@Serializable
sealed interface BootstrapRequest

/** A newcomer asks for one member. [failed] are the ones it was sent to before and could not reach. */
@Serializable
@SerialName("JOIN")
data class Join(val failed: List<Contact> = emptyList()) : BootstrapRequest

/** A node has joined, and newcomers may be sent to it. */
@Serializable
@SerialName("REGISTER")
data class Register(val contact: Contact) : BootstrapRequest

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

internal val bootstrapJson = Json
