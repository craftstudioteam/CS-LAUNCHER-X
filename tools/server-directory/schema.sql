-- CS Launcher X curated servers. Replace __ADMIN_HASH__ with a 64-character SHA-256 hex digest,
-- NEVER the admin secret itself. Apply once to a project after verifying no csx_* name collisions.
begin;
create table public.csx_servers (
  id uuid primary key default gen_random_uuid(),
  name text not null check (char_length(btrim(name)) between 1 and 80),
  address text not null default '' check (address = '' or (char_length(address) <= 259 and address ~ '^[A-Za-z0-9.-]+(:[0-9]{1,5})?$')),
  description text not null default '' check (char_length(description) <= 500),
  tags text not null default '' check (char_length(tags) <= 160),
  banner_url text not null default '' check (banner_url = '' or (char_length(banner_url) <= 2048 and banner_url ~ '^https://')),
  icon_url text not null default '' check (icon_url = '' or (char_length(icon_url) <= 2048 and icon_url ~ '^https://')),
  featured boolean not null default false,
  coming_soon boolean not null default false,
  published boolean not null default true,
  sort_order integer not null default 100 check (sort_order between 0 and 9999),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check (coming_soon or address <> '')
);
create table public.csx_directory_secret (
  singleton boolean primary key default true check (singleton),
  secret_hash bytea not null check (octet_length(secret_hash) = 32)
);
insert into public.csx_directory_secret (singleton, secret_hash) values (true, decode('__ADMIN_HASH__', 'hex'));
alter table public.csx_servers enable row level security;
alter table public.csx_directory_secret enable row level security;
revoke all on public.csx_directory_secret from public, anon, authenticated;
revoke all on public.csx_servers from public, anon, authenticated;
grant select on public.csx_servers to anon, authenticated;
create policy "public can read published directory" on public.csx_servers for select to anon, authenticated using (published = true);

create function public.csx_verify_directory_key(p_key text) returns boolean language sql security definer
  set search_path = pg_catalog, public, extensions as $$
  select coalesce((select secret_hash = extensions.digest(convert_to(coalesce(p_key, ''), 'UTF8'), 'sha256') from public.csx_directory_secret where singleton), false)
$$;
revoke all on function public.csx_verify_directory_key(text) from public, anon, authenticated;
-- The image-upload Edge Function validates a directory capability using its server-only service role.
grant execute on function public.csx_verify_directory_key(text) to service_role;

create function public.csx_directory_list(p_key text) returns setof public.csx_servers language plpgsql security definer
  set search_path = pg_catalog, public, extensions as $$
begin
  if not public.csx_verify_directory_key(p_key) then raise exception 'unauthorized' using errcode = '42501'; end if;
  return query select s.* from public.csx_servers s order by s.featured desc, s.sort_order asc, s.name asc;
end $$;

create function public.csx_directory_save(p_key text, p_data jsonb) returns public.csx_servers language plpgsql security definer
  set search_path = pg_catalog, public, extensions as $$
declare r public.csx_servers; v_id uuid;
begin
  if not public.csx_verify_directory_key(p_key) then raise exception 'unauthorized' using errcode = '42501'; end if;
  if jsonb_typeof(p_data) <> 'object' then raise exception 'invalid server data'; end if;
  v_id := nullif(p_data->>'id', '')::uuid;
  if v_id is null then
    insert into public.csx_servers (name,address,description,tags,banner_url,icon_url,featured,coming_soon,published,sort_order)
    values (btrim(coalesce(p_data->>'name','')),btrim(coalesce(p_data->>'address','')),btrim(coalesce(p_data->>'description','')),
      btrim(coalesce(p_data->>'tags','')),btrim(coalesce(p_data->>'banner_url','')),btrim(coalesce(p_data->>'icon_url','')),
      coalesce((p_data->>'featured')::boolean,false),coalesce((p_data->>'coming_soon')::boolean,false),
      coalesce((p_data->>'published')::boolean,true),coalesce((p_data->>'sort_order')::integer,100)) returning * into r;
  else
    update public.csx_servers s set name=btrim(coalesce(p_data->>'name','')),address=btrim(coalesce(p_data->>'address','')),
      description=btrim(coalesce(p_data->>'description','')),tags=btrim(coalesce(p_data->>'tags','')),
      banner_url=btrim(coalesce(p_data->>'banner_url','')),icon_url=btrim(coalesce(p_data->>'icon_url','')),
      featured=coalesce((p_data->>'featured')::boolean,false),coming_soon=coalesce((p_data->>'coming_soon')::boolean,false),
      published=coalesce((p_data->>'published')::boolean,true),sort_order=coalesce((p_data->>'sort_order')::integer,100),updated_at=now()
    where s.id=v_id returning s.* into r;
    if not found then raise exception 'server not found'; end if;
  end if;
  return r;
end $$;

create function public.csx_directory_delete(p_key text, p_id uuid) returns boolean language plpgsql security definer
  set search_path = pg_catalog, public, extensions as $$
begin
  if not public.csx_verify_directory_key(p_key) then raise exception 'unauthorized' using errcode = '42501'; end if;
  delete from public.csx_servers where id=p_id;
  return found;
end $$;
revoke all on function public.csx_directory_list(text), public.csx_directory_save(text,jsonb), public.csx_directory_delete(text,uuid) from public;
grant execute on function public.csx_directory_list(text), public.csx_directory_save(text,jsonb), public.csx_directory_delete(text,uuid) to anon;

-- Preserve the launcher's current curated servers; an admin may edit/delete these.
insert into public.csx_servers(name,address,tags,featured,sort_order) values
('Hypixel','mc.hypixel.net','MINIGAMES · SKYBLOCK',false,100),
('DonutSMP','donutsmp.net','SURVIVAL · ECONOMY · PVP',false,200),
('EliteSMP','play.elitesmp.fun','MINECRAFT SERVER',false,300);
notify pgrst, 'reload schema';
commit;
