package com.bcova.namplayer.t3k

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.jsonPrimitive

// Data shapes from the TONE3000 API v1 (https://www.tone3000.com/api#types).
// Only the fields the app uses are listed; unknown fields are ignored.

/**
 * IDs as text. The docs say some IDs are numbers, but the live API sends some as text
 * (e.g. user IDs are UUIDs like "c5b78330-…"). Accepting both keeps the app working either way.
 */
object FlexibleIdSerializer : KSerializer<String> {
    override val descriptor = PrimitiveSerialDescriptor("FlexibleId", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String =
        if (decoder is JsonDecoder) decoder.decodeJsonElement().jsonPrimitive.content
        else decoder.decodeString()

    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

typealias T3kId = @Serializable(with = FlexibleIdSerializer::class) String

@Serializable
data class Session(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Long,
)

/** Sign-in with a code (OAuth device flow): show [userCode], the user enters it at [verificationUri]. */
@Serializable
data class DeviceCode(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val verificationUri: String,
    @SerialName("verification_uri_complete") val verificationUriComplete: String? = null,
    @SerialName("expires_in") val expiresIn: Int = 600,
    val interval: Int = 5,
)

@Serializable
data class T3kUser(
    val id: T3kId,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("is_verified") val isVerified: Boolean = false,
    val url: String? = null,
) {
    /** display_name is only set for verified creators; fall back to username. */
    val shownName: String get() = displayName ?: username
}

@Serializable
data class Tone(
    val id: T3kId,
    val title: String,
    val description: String? = null,
    val user: T3kUser,
    val gear: String? = null,
    val format: String,
    val images: List<String>? = null,
    val sizes: List<String> = emptyList(),
    @SerialName("models_count") val modelsCount: Int = 0,
    @SerialName("a2_models_count") val a2ModelsCount: Int = 0,
    @SerialName("downloads_count") val downloadsCount: Int = 0,
    @SerialName("favorites_count") val favoritesCount: Int = 0,
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    val license: String? = null,
    val url: String? = null,
) {
    val imageUrl: String? get() = images?.firstOrNull()

    /** The app can play NAM captures and IRs; other formats (AIDA-X, Proteus…) aren't supported. */
    val isSupported: Boolean get() = format == FORMAT_NAM || format == FORMAT_IR

    val formatLabel: String
        get() = when (format) {
            FORMAT_NAM -> "NAM"
            FORMAT_IR -> "IR"
            "aida-x" -> "AIDA-X"
            "aa-snapshot" -> "AA Snapshot"
            "proteus" -> "Proteus"
            else -> format.uppercase()
        }

    val gearLabel: String
        get() = when (gear) {
            "amp" -> "Amp"
            "amp-cab", "full-rig" -> "Amp + Cab"
            "pedal" -> "Pedal"
            "outboard" -> "Outboard"
            "cab" -> if (format == FORMAT_IR) "Cabinet" else "Cab"
            "space" -> "Space"
            "experimental" -> "Experimental"
            null -> if (format == FORMAT_IR) "Cabinet" else ""
            else -> gear.replaceFirstChar { it.uppercase() }
        }

    companion object {
        const val FORMAT_NAM = "nam"
        const val FORMAT_IR = "ir"
    }
}

@Serializable
data class ToneModel(
    val id: T3kId,
    val name: String,
    @SerialName("model_url") val modelUrl: String,
    val size: String? = null,
    @SerialName("tone_id") val toneId: T3kId,
    @SerialName("architecture_version") val architecture: String? = null,
) {
    val sizeLabel: String
        get() = listOfNotNull(
            size?.replaceFirstChar { it.uppercase() },
            if (architecture == "2") "A2" else null,
        ).joinToString(" · ")
}

@Serializable
data class Paginated<T>(
    val data: List<T>,
    val page: Int = 1,
    @SerialName("total_pages") val totalPages: Int = 1,
    val total: Int = 0,
)

@Serializable
data class DataList<T>(val data: List<T>)

/** A creator with public tones (GET /users). display_name is only set for verified creators. */
@Serializable
data class PublicUser(
    val id: T3kId,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("is_verified") val isVerified: Boolean = false,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val bio: String? = null,
    @SerialName("tones_count") val tonesCount: Int = 0,
    @SerialName("models_count") val modelsCount: Int = 0,
    @SerialName("downloads_count") val downloadsCount: Int = 0,
    @SerialName("favorites_count") val favoritesCount: Int = 0,
) {
    val shownName: String get() = displayName ?: username
}

/** A capture that sounds like what you searched near (Tone2Vec). similarity: 1 = identical. */
@Serializable
data class SimilarModel(val similarity: Double, val model: ToneModel, val tone: Tone)

/** Where to PUT an audio clip before it can be matched. */
@Serializable
data class AudioUpload(
    @SerialName("upload_id") val uploadId: String,
    val url: String,
    val method: String = "PUT",
    val headers: Map<String, String> = emptyMap(),
)

/** The Tone2Vec vector of a clip: 128 numbers describing how it sounds. */
@Serializable
data class AudioEmbedding(val embedding: List<Double>, val seconds: Double = 0.0)

/** A tag or a make (brand/model) with how many public tones use it. */
@Serializable
data class NamedCount(
    val id: T3kId,
    val name: String,
    @SerialName("tones_count") val tonesCount: Int = 0,
)
