package io.github.luka380.peermarket.shared.id

import com.github.f4b6a3.uuid.UuidCreator

actual object UuidV7 {
    actual fun newString(): String = UuidCreator.getTimeOrderedEpoch().toString()
}
