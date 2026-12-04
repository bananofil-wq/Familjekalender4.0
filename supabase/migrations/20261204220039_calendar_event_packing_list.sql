-- Shared packing templates can belong to one event or to its confirmed series.
-- A check belongs to exactly one occurrence; there is never a series-wide check.
create table public.calendar_packing_items (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families(id) on delete cascade,
    event_id uuid references public.calendar_events(id) on delete cascade,
    series_id uuid,
    label text not null check (char_length(btrim(label)) between 1 and 80),
    created_at timestamptz not null default now(),
    check ((event_id is null) <> (series_id is null))
);
create index calendar_packing_events on public.calendar_packing_items (family_id, event_id) where event_id is not null;
create index calendar_packing_series on public.calendar_packing_items (family_id, series_id) where series_id is not null;

create table public.calendar_packing_checks (
    event_id uuid not null references public.calendar_events(id) on delete cascade,
    item_id uuid not null references public.calendar_packing_items(id) on delete cascade,
    primary key (event_id, item_id)
);
create index calendar_packing_checks_items on public.calendar_packing_checks (item_id);

alter table public.calendar_packing_items enable row level security;
alter table public.calendar_packing_checks enable row level security;
revoke all on public.calendar_packing_items, public.calendar_packing_checks from public, anon, authenticated;
grant select, delete on public.calendar_packing_items, public.calendar_packing_checks to anon;
grant insert (id, family_id, event_id, series_id, label) on public.calendar_packing_items to anon;
grant insert (event_id, item_id) on public.calendar_packing_checks to anon;

-- Same family-code authorization as calendar_event_handoffs. Restrict lists
-- to manual calendar activities, never reminders, imported entries or birthdays.
create policy calendar_packing_items_by_family on public.calendar_packing_items
for all to anon using (
    exists (
        select 1 from public.families f
        where f.id = calendar_packing_items.family_id
            and f.join_code = upper(coalesce(
                (select current_setting('request.headers', true)::jsonb ->> 'x-family-code'), ''))
    ) and exists (
        select 1 from public.calendar_events e
        where e.family_id = calendar_packing_items.family_id
            and (e.id = calendar_packing_items.event_id or e.series_id = calendar_packing_items.series_id)
            and e.source in ('manual', 'manual_no_time')
            and ltrim(e.title) not like '🔔%' and ltrim(e.title) not like '🌈%'
    )
);
-- The packing item subquery is itself protected by family-code RLS.
create policy calendar_packing_checks_by_occurrence on public.calendar_packing_checks
for all to anon using (
    exists (
        select 1 from public.calendar_packing_items i
        join public.calendar_events e on e.id = calendar_packing_checks.event_id and e.family_id = i.family_id
        where i.id = calendar_packing_checks.item_id
            and (i.event_id = e.id or i.series_id = e.series_id)
            and e.source in ('manual', 'manual_no_time')
            and ltrim(e.title) not like '🔔%' and ltrim(e.title) not like '🌈%'
    )
);
notify pgrst, 'reload schema';
