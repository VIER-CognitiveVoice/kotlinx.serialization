/*
 * Copyright 2017-2021 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license.
 */

package kotlinx.serialization.json.internal

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

internal class JsonTreeReader(
    configuration: JsonConfiguration,
    private val lexer: AbstractJsonLexer
) {
    private val isLenient = configuration.isLenient
    private val trailingCommaAllowed = configuration.allowTrailingComma
    @OptIn(ExperimentalSerializationApi::class)
    private val duplicateKeysAllowed = configuration.allowDuplicateKeys
    @OptIn(ExperimentalSerializationApi::class)
    private val maxNestingDepth = configuration.maxNestingDepth
    private var stackDepth = lexer.path.currentDepth

    private fun readObject(): JsonElement = readObjectImpl {
        read()
    }

    private suspend fun DeepRecursiveScope<Unit, JsonElement>.readObject(): JsonElement =
        readObjectImpl { callRecursive(Unit) }

    private inline fun readObjectImpl(reader: () -> JsonElement): JsonObject {
        lexer.consumeNextToken(TC_BEGIN_OBJ)
        lexer.path.pushDescriptor(JsonObjectSerializer.descriptor, checkNestingDepth = false)

        if (lexer.peekNextToken() == TC_COMMA) lexer.fail("Unexpected leading comma")
        val result = linkedMapOf<String, JsonElement>()
        while (lexer.canConsumeValue()) {
            lexer.path.resetCurrentMapKey()
            // Read key and value
            val key = if (isLenient) lexer.consumeStringLenient() else lexer.consumeString()
            if (!duplicateKeysAllowed) {
                if (key in result) {
                    throw SerializationException("Duplicate key '$key' found")
                }
            }
            lexer.consumeNextToken(TC_COLON)

            lexer.path.updateCurrentMapKey(key)
            val element = reader()
            result[key] = element
            // Verify the next token
            lexer.consumeCommaOrPeekEnd(
                allowTrailing = trailingCommaAllowed,
                expectedEnd = '}',
            )
        }

        lexer.consumeNextToken(TC_END_OBJ)
        lexer.path.popDescriptor()

        return JsonObject(result)
    }

    private fun readArray(): JsonElement {
        lexer.consumeNextToken(TC_BEGIN_LIST)
        lexer.path.pushDescriptor(JsonArraySerializer.descriptor, checkNestingDepth = false)

        // Prohibit leading comma
        if (lexer.peekNextToken() == TC_COMMA) lexer.fail("Unexpected leading comma")
        val result = arrayListOf<JsonElement>()
        while (lexer.canConsumeValue()) {
            lexer.path.updateDescriptorIndex(result.size)
            val element = read()
            result.add(element)
            lexer.consumeCommaOrPeekEnd(
                allowTrailing = trailingCommaAllowed,
                expectedEnd = ']',
                entity = "array"
            )
        }
        lexer.consumeNextToken(TC_END_LIST)
        lexer.path.popDescriptor()

        return JsonArray(result)
    }

    private fun readValue(isString: Boolean): JsonPrimitive {
        val string = if (isLenient || !isString) {
            lexer.consumeStringLenient()
        } else {
            lexer.consumeString()
        }
        if (!isString && string == NULL) return JsonNull
        return JsonLiteral(string, isString)
    }

    fun read(): JsonElement {
        return when (val token = lexer.peekNextToken()) {
            TC_STRING -> readValue(isString = true)
            TC_OTHER -> readValue(isString = false)
            TC_BEGIN_OBJ -> {
                /*
                 * If the object has the depth of 200 (an arbitrary "good enough" constant),
                 * but not greater than maxNestingDepth, it means
                 * that it's time to switch to stackless recursion to avoid StackOverflowError for 'pure parsing' cases
                 * (see https://github.com/Kotlin/kotlinx.serialization/issues/1594)
                 * This case is quite rare and specific, so more complex nestings (e.g. through
                 * the chain of JsonArray and JsonElement) are not supported.
                 */
                ++stackDepth
                if (stackDepth >= maxNestingDepth) {
                    jsonTooNested(maxNestingDepth)
                }
                val result: JsonElement
                if (stackDepth == 200) {
                    --stackDepth // readDeepRecursive() calls its own withStackControl {}, so we should decrease depth before, not after.
                    result = readDeepRecursive()
                } else {
                    result = readObject()
                    --stackDepth
                }

                result
            }
            TC_BEGIN_LIST -> withDepthControl { readArray() }
            else -> lexer.fail("Cannot read Json element because of unexpected ${tokenDescription(token)}")
        }
    }

    private fun readDeepRecursive(): JsonElement = DeepRecursiveFunction<Unit, JsonElement> {
        when (lexer.peekNextToken()) {
            TC_STRING -> readValue(isString = true)
            TC_OTHER -> readValue(isString = false)
            TC_BEGIN_OBJ -> withDepthControl { readObject() }
            TC_BEGIN_LIST -> withDepthControl { readArray() }
            else -> lexer.fail("Can't begin reading element, unexpected token")
        }
    }.invoke(Unit)

    private inline fun withDepthControl(read: () -> JsonElement): JsonElement {
        if (++stackDepth >= maxNestingDepth) {
            jsonTooNested(maxNestingDepth)
        }
        val result = read()
        --stackDepth
        return result
    }
}

// It is also possible to use [AbstractJsonLexer.fail], but path and position are largely irrelevant to this type of error.
@OptIn(ExperimentalSerializationApi::class)
internal fun jsonTooNested(maxStackDepth: Int): Nothing {
    throw decodingExceptionOf(
        "Json input is too nested and may be impossible to parse without stack overflow.",
        "Current nesting limit is $maxStackDepth. To adjust it, use 'maxNestingDepth' in 'Json {}' builder."
    )
}