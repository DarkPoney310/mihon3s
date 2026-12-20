package mihon.sync.supabase

class InMemorySessions(var session: SupabaseSession? = null) : SessionStore {

    override suspend fun get() = session

    override suspend fun set(session: SupabaseSession?) {
        this.session = session
    }
}
