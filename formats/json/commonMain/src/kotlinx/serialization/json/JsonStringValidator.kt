package kotlinx.serialization.json

import kotlinx.serialization.*

/**
 * Validates every string (keys and values) read by [Json] during decoding.
 *
 * @see JsonBuilder.stringValidator
 */
@ExperimentalSerializationApi
public fun interface JsonStringValidator {
    /**
     * Returns an error message if [string] must be rejected, `null` otherwise.
     */
    public fun validate(string: String): String?
}
