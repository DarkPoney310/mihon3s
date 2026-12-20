package mihon.sync.supabase

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import mihon.sync.supabase.InvalidSupabaseConfigException.Reason
import okio.ByteString.Companion.encodeUtf8
import org.junit.jupiter.api.Test

class SupabaseConfigTest {

    @Test
    fun `the address is found in what can be copied from the dashboard`() {
        listOf(
            "https://project.supabase.co",
            " project.supabase.co/ ",
            "https://project.supabase.co/rest/v1/",
            "https://project.supabase.co/?a=b#c",
        )
            .forEach { SupabaseConfig.parse(it, "key").projectUrl.toString() shouldBe "https://project.supabase.co/" }
    }

    @Test
    fun `a self hosted project keeps its port and path`() {
        val config = SupabaseConfig.parse("https://home.example:8443/supabase/", " key ")

        config.projectUrl.toString() shouldBe "https://home.example:8443/supabase/"
        config.publicKey shouldBe "key"
        config.isHosted shouldBe false
    }

    @Test
    fun `what isn't an address is refused`() {
        listOf("", "project", "https://", "ftp://project.supabase.co", "my project.co").forEach {
            reasonOf(it) shouldBe Reason.Url
        }
    }

    @Test
    fun `http is only for the local network`() {
        listOf(
            "localhost:54321",
            "192.168.1.5:8000",
            "10.0.2.2",
            "172.16.0.1",
            "172.31.255.1",
            "nas.local",
            "127.0.0.1",
        )
            .forEach { SupabaseConfig.parse("http://$it", "key").projectUrl.isHttps shouldBe false }
        listOf("project.supabase.co", "172.32.0.1", "192.169.1.1", "10.example.com", "8.8.8.8").forEach {
            reasonOf("http://$it") shouldBe Reason.InsecureUrl
        }
    }

    @Test
    fun `secret keys are refused`() {
        fun token(role: String) = "e30." + """{"role":"$role"}""".encodeUtf8().base64Url().trimEnd('=') + ".signature"

        reasonOf("https://project.supabase.co", "sb_secret_abc") shouldBe Reason.SecretKey
        reasonOf("https://project.supabase.co", token("service_role")) shouldBe Reason.SecretKey
        SupabaseConfig.parse("https://project.supabase.co", token("anon")).publicKey shouldBe token("anon")
        SupabaseConfig.parse("https://project.supabase.co", "sb_publishable_a.b.c").publicKey shouldBe
            "sb_publishable_a.b.c"
    }

    private fun reasonOf(url: String, key: String = "key"): Reason =
        shouldThrow<InvalidSupabaseConfigException> { SupabaseConfig.parse(url, key) }.reason
}
