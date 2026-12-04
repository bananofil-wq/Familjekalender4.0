-- Cover occurrence deletion/cascade and keep the family-code read invariant
-- across rows within a request.
create index calendar_packing_items_occurrence on public.calendar_packing_items (event_id);
alter policy calendar_packing_items_by_family on public.calendar_packing_items using (
    exists (
        select 1 from public.families f
        where f.id = calendar_packing_items.family_id
            and f.join_code = upper(coalesce(
                nullif((select current_setting('request.headers', true)), '')::jsonb ->> 'x-family-code', ''))
    ) and exists (
        select 1 from public.calendar_events e
        where e.family_id = calendar_packing_items.family_id
            and (e.id = calendar_packing_items.event_id or e.series_id = calendar_packing_items.series_id)
            and e.source in ('manual', 'manual_no_time')
            and ltrim(e.title) not like '🔔%' and ltrim(e.title) not like '🌈%'
    )
);
