-- Optional shared responsibility records. Older clients need no schema changes.
create table public.calendar_event_handoffs (
    event_id uuid not null references public.calendar_events(id) on delete cascade,
    family_id uuid not null references public.families(id) on delete cascade,
    task text not null check (task in ('PICKUP', 'DROPOFF', 'PREPARE')),
    assignee_id uuid references public.family_members(id) on delete cascade,
    accepted boolean not null default false check (not accepted or assignee_id is not null),
    event_slot text not null check (length(event_slot) between 1 and 96),
    version uuid not null,
    primary key (event_id, task)
);

create index calendar_event_handoffs_family_assignee_idx
    on public.calendar_event_handoffs (family_id, assignee_id);
create index calendar_event_handoffs_assignee_idx
    on public.calendar_event_handoffs (assignee_id) where assignee_id is not null;

alter table public.calendar_event_handoffs enable row level security;
revoke all on public.calendar_event_handoffs from public, anon, authenticated;
grant select, insert, delete on public.calendar_event_handoffs to anon;
grant update (assignee_id, accepted, event_slot, version) on public.calendar_event_handoffs to anon;

-- The app's existing X-Family-Code model is used. The referenced event and
-- optional assignee must both belong to the same family. No private reminder
-- inbox data, or references to a foreign family, are eligible.
create policy calendar_event_handoffs_by_family_code
on public.calendar_event_handoffs
for all to anon
using (
    exists (
        select 1 from public.families f
        where f.id = calendar_event_handoffs.family_id
          and f.join_code = upper(coalesce(
              (select current_setting('request.headers', true)::jsonb ->> 'x-family-code'), ''))
    )
    and exists (
        select 1 from public.calendar_events e
        where e.id = calendar_event_handoffs.event_id and e.family_id = calendar_event_handoffs.family_id
          and coalesce(e.source, '') !~* 'privat|reminder'
          and ltrim(e.title) not like '🔔%'
    )
)
with check (
    exists (
        select 1 from public.families f
        where f.id = calendar_event_handoffs.family_id
          and f.join_code = upper(coalesce(
              (select current_setting('request.headers', true)::jsonb ->> 'x-family-code'), ''))
    )
    and exists (
        select 1 from public.calendar_events e
        where e.id = calendar_event_handoffs.event_id and e.family_id = calendar_event_handoffs.family_id
          and coalesce(e.source, '') !~* 'privat|reminder'
          and ltrim(e.title) not like '🔔%'
    )
    and (
        assignee_id is null or exists (
            select 1 from public.family_members m
            where m.id = calendar_event_handoffs.assignee_id and m.family_id = calendar_event_handoffs.family_id
        )
    )
);
