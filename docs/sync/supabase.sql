-- Prepares a Supabase project for the sync of mihon3s. Paste it in the SQL editor and run it.
-- Running it again updates the functions and keeps the data.

-- What each user syncs, one row per manga, category and so on
create table if not exists public.sync_records (
    user_id uuid not null default auth.uid() references auth.users on delete cascade,
    entity text not null,
    key text not null,
    payload bytea not null,
    -- Set when it was deleted: when, in epoch milliseconds, and by which device
    deleted_at bigint,
    deleted_by text,
    -- The device that wrote it last
    device_id text not null,
    version bigint not null,
    primary key (user_id, entity, key)
);

create index if not exists sync_records_user_id_version_index on public.sync_records (user_id, version);

-- The last version of each user's records. Apps listen to it to know when another device has written
create table if not exists public.sync_heads (
    user_id uuid primary key default auth.uid() references auth.users on delete cascade,
    version bigint not null,
    device_id text not null
);

-- Users only see their own rows, and only once signed in
alter table public.sync_records enable row level security;
alter table public.sync_heads enable row level security;

drop policy if exists "Own records" on public.sync_records;
create policy "Own records" on public.sync_records for all to authenticated
    using (user_id = (select auth.uid()))
    with check (user_id = (select auth.uid()));

drop policy if exists "Own head" on public.sync_heads;
create policy "Own head" on public.sync_heads for all to authenticated
    using (user_id = (select auth.uid()))
    with check (user_id = (select auth.uid()));

revoke all on public.sync_records, public.sync_heads from anon, authenticated;
grant select, insert, update, delete on public.sync_records to authenticated;
-- Never deleted, as versions starting over would go unnoticed by devices that have seen higher ones
grant select, insert, update on public.sync_heads to authenticated;

-- Writes the records nobody else has changed since the version the device expects. Returns their new versions in the
-- same order, null for those it refused.
create or replace function public.push_records(device_id text, records jsonb)
returns bigint[]
language plpgsql
security invoker
set search_path = ''
as $$
declare
    current_user_id uuid := auth.uid();
    last_version bigint;
    first_version bigint;
    item jsonb;
    versions bigint[] := '{}';
begin
    insert into public.sync_heads (user_id, version, device_id)
    values (current_user_id, 0, push_records.device_id)
    on conflict (user_id) do nothing;

    -- One push at a time for each user, or a version could show up after a higher one was already received
    select h.version into strict last_version
    from public.sync_heads h
    where h.user_id = current_user_id
    for update;
    first_version := last_version;

    for item in
        select e.value
        from jsonb_array_elements(push_records.records) with ordinality e
        order by e.ordinality
    loop
        insert into public.sync_records as r (
            user_id, entity, key, payload, deleted_at, deleted_by, device_id, version
        )
        values (
            current_user_id,
            item ->> 'entity',
            item ->> 'key',
            decode(item ->> 'payload', 'base64'),
            (item ->> 'deleted_at')::bigint,
            item ->> 'deleted_by',
            push_records.device_id,
            last_version + 1
        )
        on conflict (user_id, entity, key) do update
        set payload = excluded.payload,
            deleted_at = excluded.deleted_at,
            deleted_by = excluded.deleted_by,
            device_id = excluded.device_id,
            version = excluded.version
        -- A device knows what it wrote itself, even when the connection was lost before it got the version
        where r.version = (item ->> 'expected_version')::bigint
        or r.device_id = excluded.device_id;

        if found then
            last_version := last_version + 1;
            versions := versions || last_version;
        else
            versions := versions || null::bigint;
        end if;
    end loop;

    if last_version > first_version then
        update public.sync_heads h
        set version = last_version, device_id = push_records.device_id
        where h.user_id = current_user_id;
    end if;

    return versions;
end;
$$;

-- Deletes for good the given records, unless they were written since, and those that were deleted before a time
create or replace function public.purge_records(records jsonb, deleted_before bigint)
returns void
language sql
security invoker
set search_path = ''
as $$
    delete from public.sync_records r
    using jsonb_array_elements(purge_records.records) item
    where r.user_id = (select auth.uid())
    and r.entity = item ->> 'entity'
    and r.key = item ->> 'key'
    and r.version = (item ->> 'version')::bigint;

    delete from public.sync_records r
    where r.user_id = (select auth.uid())
    and r.deleted_at < purge_records.deleted_before;
$$;

-- The size of the user's records, and of the whole database, which is what the free plan limits
create or replace function public.sync_usage()
returns json
language sql
stable
security invoker
set search_path = ''
as $$
    select json_build_object(
        'records_bytes', coalesce(sum(pg_column_size(r.payload) + pg_column_size(r.key)), 0),
        'database_bytes', pg_database_size(current_database())
    )
    from public.sync_records r
    where r.user_id = (select auth.uid());
$$;

revoke execute on function
    public.push_records(text, jsonb), public.purge_records(jsonb, bigint), public.sync_usage()
from public, anon;
grant execute on function
    public.push_records(text, jsonb), public.purge_records(jsonb, bigint), public.sync_usage()
to authenticated;

-- Tells apps in real time when a head changes
do $$
begin
    if not exists (
        select 1
        from pg_publication_tables
        where pubname = 'supabase_realtime'
        and schemaname = 'public'
        and tablename = 'sync_heads'
    ) then
        alter publication supabase_realtime add table public.sync_heads;
    end if;
end;
$$;
