package mihon.sync.supabase

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.decodeBase64

/** [publicKey] is the project's publishable key, or its older anon key. */
data class SupabaseConfig(val projectUrl: HttpUrl, val publicKey: String) {

    /** False when the user runs Supabase on their own server. */
    val isHosted: Boolean get() = projectUrl.host.endsWith(".supabase.co")

    /** Where the user manages their project, null on their own server as there is no telling. */
    val dashboardUrl: String?
        get() = if (isHosted) "https://supabase.com/dashboard/project/${projectUrl.host.substringBefore('.')}" else null

    companion object {

        /** Reads what the user typed. Throws an [InvalidSupabaseConfigException] when it can't or shouldn't be used. */
        fun parse(url: String, key: String): SupabaseConfig {
            val trimmedKey = key.trim()
            if (isSecret(
                    trimmedKey,
                )
            ) {
                throw InvalidSupabaseConfigException(InvalidSupabaseConfigException.Reason.SecretKey)
            }

            val trimmedUrl = url.trim()
            val parsed = (if ("://" in trimmedUrl) trimmedUrl else "https://$trimmedUrl").toHttpUrlOrNull()
            if (parsed == null || ('.' !in parsed.host && parsed.host != "localhost")) {
                throw InvalidSupabaseConfigException(InvalidSupabaseConfigException.Reason.Url)
            }
            if (!parsed.isHttps && !parsed.isLocal) {
                throw InvalidSupabaseConfigException(InvalidSupabaseConfigException.Reason.InsecureUrl)
            }

            // The dashboard shows the address of the REST API too
            val path = parsed.encodedPath.substringBefore("/rest/v1").trimEnd('/') + "/"
            return SupabaseConfig(parsed.newBuilder().encodedPath(path).query(null).fragment(null).build(), trimmedKey)
        }

        /** Secret keys open the data of every user of the project, so they have no place on a phone. */
        private fun isSecret(key: String): Boolean {
            if (key.startsWith("sb_secret_")) return true
            val claims = key.split('.').getOrNull(1)?.decodeBase64()?.utf8() ?: return false
            return try {
                Json.parseToJsonElement(claims).jsonObject["role"]?.jsonPrimitive?.content == "service_role"
            } catch (_: SerializationException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
        }

        private val HttpUrl.isLocal: Boolean
            get() = host == "localhost" || host.endsWith(".local") || PRIVATE_ADDRESS.matches(host)

        private val PRIVATE_ADDRESS = Regex("""(10|127|192\.168|172\.(1[6-9]|2\d|3[01]))(\.\d+)+""")
    }
}

class InvalidSupabaseConfigException(val reason: Reason) : Exception("Invalid Supabase project: $reason") {
    enum class Reason {
        Url,

        /** Passwords and data would be sent in clear over the internet. */
        InsecureUrl,
        SecretKey,
    }
}
