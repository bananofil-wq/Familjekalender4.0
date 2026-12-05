seed() {
    local id="$1" theme="${2:-LOPPAN_WIDGET}" day app dir owner f
    app=se.familjekalender.app
    dir=/data/user/0/$app
    day=$(a shell date +%F | tr -d '\r')
    owner=$(a shell "stat -c '%u:%g' $dir" | tr -d '\r')
    [[ "$owner" =~ ^[0-9]+:[0-9]+$ ]] || return 1
    python3 - "$id" "$day" "$theme" <<'PY2'
import sys,json,xml.etree.ElementTree as ET
from pathlib import Path
widget,day,theme=sys.argv[1:]
out=Path('/tmp/loppan-launcher-qa/test')
family='11111111-2222-4333-8444-555555555555'
mid='eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee'
def save(name, vals, bools={}):
 root=ET.Element('map')
 for key,val in vals.items(): ET.SubElement(root,'string',name=key).text=val
 for key,val in bools.items(): ET.SubElement(root,'boolean',name=key,value=str(val).lower())
 ET.ElementTree(root).write(out/(name+'.xml'),encoding='utf-8',xml_declaration=True)
save('family_calendar', dict(family_id=family,family_code='WIDGET-QA-LOCAL',family_name='Testfamilj',
     device_member_id=mid,widget_visual_theme=theme),
     {'widget_sunset_activated_20261114_v2':True,'identity_prompt_confirmed_20260916_v2_'+family:True})
save('familjekalender_update_info',{'last_shown_version':'4.3.20261205.1124'})
event_id='00000000-0000-4000-8000-000000000001'
rows=[dict(eventId=event_id,date=day,who='Alex',activity='Tvätt',time='17:30–23:59',
           endDate=day,laundry=True,color=-3800492)]
if widget!='-':
 save('family_calendar_widget',{f'cached_family_{widget}':family,
      f'cached_summary_{widget}':json.dumps(dict(date=day,status='1 aktivitet',todo='✓  1 To-Do   ›',shopping='🛒  3 inköp   ›')),
      f'cached_rows_{widget}':json.dumps(rows,ensure_ascii=False)})
for name,rows in {
'members':[{'id':mid,'name':'Alex','role':'Vuxen','colorArgb':4293826047}],
'events':[{'id':event_id,'title':'Tvätt','date':day,'time':'17:30','memberId':mid,'source':'laundry','endDate':day,'endTime':'23:59','seriesId':None}],
'shopping':[]
}.items():
 (out/f'family_{family}_{name}.json').write_text(json.dumps({'saved_at':day+'T00:00:00Z','rows':rows}))
PY2
    a shell am force-stop "$app"
    a shell "mkdir -p $dir/shared_prefs $dir/no_backup"
    a push /tmp/loppan-launcher-qa/test/portrait.png /data/local/tmp/fc-portrait.png
    a shell "cp /data/local/tmp/fc-portrait.png $dir/no_backup/widget_loppan_portrait.png"
    for f in /tmp/loppan-launcher-qa/test/family_calendar*.xml /tmp/loppan-launcher-qa/test/familjekalender_update_info.xml; do
      a push "$f" "/data/local/tmp/${f##*/}"
      a shell "cp /data/local/tmp/${f##*/} $dir/shared_prefs/${f##*/}"
    done
    for f in /tmp/loppan-launcher-qa/test/family_*.json; do
      a push "$f" "/data/local/tmp/${f##*/}"
      a shell "cp /data/local/tmp/${f##*/} $dir/no_backup/${f##*/}"
    done
    a shell "chown -R $owner $dir/shared_prefs $dir/no_backup; restorecon -RF $dir/shared_prefs $dir/no_backup"
    a shell am start -W -n "$app/.MainActivity" --ei open_tab 4
    if [ "$id" != - ]; then
        a shell am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n "$app/.FamilyCalendarWidget" --eia appWidgetIds "$id"
    fi
}
