begin;

create extension if not exists postgis with schema extensions;
create table public.incidents (
    id uuid primary key,
    author_id uuid not null references auth.users on delete cascade,
    title text not null check (char_length(trim(title)) between 5 and 100),
    description text not null check (char_length(trim(description)) between 10 and 1000),
    category text not null check (category in ('ROAD','LIGHT','WASTE','WATER','OTHER')),
    latitude double precision not null check (latitude between -90 and 90),
    longitude double precision not null check (longitude between -180 and 180),
    location extensions.geography(Point, 4326) generated always as
        (extensions.st_setsrid(extensions.st_makepoint(longitude, latitude),4326)::extensions.geography) stored,
    status text not null default 'PENDING' check (status in ('PENDING','REVIEW','RESOLVED')),
    photo_path text not null check (photo_path = author_id::text || '/' || id::text || '.jpg'),
    votes integer not null default 0 check (votes >= 0),
    created_at timestamptz not null default now()
);
create index incidents_location_idx on public.incidents using gist(location);
create table public.incident_votes (
    incident_id uuid not null references public.incidents on delete cascade,
    user_id uuid not null references auth.users on delete cascade,
    primary key (incident_id, user_id)
);
alter table public.incidents enable row level security;
alter table public.incident_votes enable row level security;
revoke all on public.incidents, public.incident_votes from anon, authenticated;
grant select on public.incidents to anon, authenticated;
grant insert (id, author_id, title, description, category, latitude, longitude, photo_path)
    on public.incidents to authenticated;
grant update (status) on public.incidents to authenticated;
create policy community_read on public.incidents for select to anon, authenticated using (true);
create policy author_insert on public.incidents for insert to authenticated
    with check ((select auth.uid()) = author_id
        and exists (select 1 from storage.objects
                    where bucket_id = 'incident-photos' and name = photo_path));
create policy author_status on public.incidents for update to authenticated
    using ((select auth.uid()) = author_id) with check ((select auth.uid()) = author_id);

create function public.nearby(latitude double precision, longitude double precision, radius_km integer)
returns setof public.incidents
language sql stable security invoker set search_path = ''
as $$
    select i.* from public.incidents i where extensions.st_dwithin(
        i.location, extensions.st_setsrid(extensions.st_makepoint($2,$1),4326)::extensions.geography,
        least(greatest($3,1),50) * 1000
    ) order by i.location operator(extensions.<->)
        extensions.st_setsrid(extensions.st_makepoint($2,$1),4326)::extensions.geography,
        i.id limit 500;
$$;
revoke all on function public.nearby(double precision,double precision,integer) from public;
grant execute on function public.nearby(double precision,double precision,integer) to anon, authenticated;

create function public.confirm_incident(report_id uuid) returns boolean
language plpgsql security definer set search_path = '' as $$
declare voter uuid := auth.uid();
begin
    if voter is null then raise exception 'Autenticación requerida'; end if;
    insert into public.incident_votes values (report_id, voter) on conflict do nothing;
    if not found then return false; end if;
    update public.incidents set votes = votes + 1 where id = report_id;
    return true;
end;
$$;
revoke all on function public.confirm_incident(uuid) from public;
grant execute on function public.confirm_incident(uuid) to authenticated;

insert into storage.buckets (id,name,public,file_size_limit,allowed_mime_types)
values ('incident-photos','incident-photos',false,2097152,array['image/jpeg']);
create policy report_photo_read on storage.objects for select to authenticated
    using (bucket_id = 'incident-photos' and (
        (storage.foldername(name))[1] = (select auth.uid())::text
        or exists (select 1 from public.incidents i where i.photo_path = name)
    ));
create policy report_photo_insert on storage.objects for insert to authenticated
    with check (bucket_id = 'incident-photos'
        and (storage.foldername(name)) = array[(select auth.uid())::text]
        and name ~ '^[a-f0-9-]{36}/[a-f0-9-]{36}[.]jpg$');
alter publication supabase_realtime add table public.incidents;
commit;
