package kotlinx.serialization.json

import kotlinx.serialization.*

/**
 * Processes every string (keys and values) read by [Json] during decoding.
 *
 * @see JsonBuilder.stringProcessor
 */
@ExperimentalSerializationApi
public fun interface JsonStringProcessor {
    /**
     * Returns the string to decode in place of [string], or calls [reject] to fail decoding with the given message.
     */
    public fun process(string: String, reject: (message: String) -> Nothing): String
}
