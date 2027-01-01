package io.github.jcrump97.promptdroid.engine

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

// The values of a folder's AI settings. In each enum the first entry is the closed one and later
// entries allow more, so `ordinal` orders them.

/** Whether the AI knows the folder and its prompts exist. */
@Serializable(with = VisibilitySerializer::class)
enum class Visibility { HIDDEN, VISIBLE }

/** Whether reading a prompt's text asks the user each time. */
@Serializable(with = ReadAccessSerializer::class)
enum class ReadAccess { ASK, ALWAYS }

/** Creating or changing prompts. */
@Serializable(with = WriteAccessSerializer::class)
enum class WriteAccess { NOT_ALLOWED, ASK, ALLOWED }

/** Deleting prompts. There is no standing permission, so there is no "allowed". */
@Serializable(with = DeleteAccessSerializer::class)
enum class DeleteAccess { NOT_ALLOWED, ASK }

/**
 * Whether Read, Create, Change and Delete can be set: only while the folder is Visible, since a Hidden
 * folder gives the AI nothing whatever they hold. Their values are kept while it is Hidden.
 */
val Folder.accessEditable: Boolean get() = visibility == Visibility.VISIBLE

/**
 * Reads a setting by name and gives the closed value for anything else: a name from a newer version,
 * `null`, a number or an object. A plain enum serializer throws instead, which fails the whole file,
 * and a library file that fails to load at startup is moved aside.
 */
internal open class ClosedEnumSerializer<T : Enum<T>>(name: String, private val values: List<T>) : KSerializer<T> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(name, PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: T) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): T {
        val element = (decoder as JsonDecoder).decodeJsonElement()
        val text = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
        return values.firstOrNull { it.name == text } ?: values.first()
    }
}

internal object VisibilitySerializer : ClosedEnumSerializer<Visibility>("Visibility", Visibility.entries)
internal object ReadAccessSerializer : ClosedEnumSerializer<ReadAccess>("ReadAccess", ReadAccess.entries)
internal object WriteAccessSerializer : ClosedEnumSerializer<WriteAccess>("WriteAccess", WriteAccess.entries)
internal object DeleteAccessSerializer : ClosedEnumSerializer<DeleteAccess>("DeleteAccess", DeleteAccess.entries)
