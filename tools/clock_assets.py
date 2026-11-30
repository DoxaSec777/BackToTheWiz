#!/usr/bin/env python3
"""Generate private S3 Clock resources from the user's extracted firmware."""
import json
import re
import shutil
from pathlib import Path


def coordinates(value):
    match = re.fullmatch(r'([+-])(\d{2})(\d{2})(\d{2})?([+-])(\d{3})(\d{2})(\d{2})?', value)
    if not match:
        raise ValueError('invalid ISO6709 coordinates')
    a, deg, minute, second, b, lon, lonmin, lonsec = match.groups()
    if int(minute) >= 60 or int(second or 0) >= 60 or int(lonmin) >= 60 or int(lonsec or 0) >= 60:
        raise ValueError('invalid coordinate component')
    lat = (int(deg) + int(minute)/60 + int(second or 0)/3600) * (-1 if a == '-' else 1)
    lng = (int(lon) + int(lonmin)/60 + int(lonsec or 0)/3600) * (-1 if b == '-' else 1)
    if abs(lat) > 90 or abs(lng) > 180:
        raise ValueError('coordinates outside globe')
    return lat, lng


def resource_name(path):
    return re.sub('[^a-z0-9_]', '_', Path(path).stem.lower())


def reset_generated_res(res, active):
    """Empty generated folders and drop every other density bucket.

    A stale S3 drawable-xhdpi set would otherwise shadow the S Duos hdpi originals on high-density phones.
    """
    res = Path(res)
    res.mkdir(parents=True, exist_ok=True)
    for folder in res.iterdir():
        if folder.is_dir() and folder.name.startswith('drawable-') and folder.name not in (active, 'drawable-nodpi'):
            shutil.rmtree(folder)
    for name in (active, 'drawable-nodpi', 'raw'):
        folder = res/name
        folder.mkdir(parents=True, exist_ok=True)
        for old in folder.iterdir():
            if old.is_file():
                old.unlink()
    return res/active


def generate(root):
    from PIL import Image
    firmware = root/'firmware-work'
    sduos = firmware/'sduos/decoded/ClockPackage'
    legacy = firmware/'decoded/ClockPackage'
    use_sduos = sduos.is_dir()
    source = sduos if use_sduos else legacy
    if not source.is_dir():
        raise FileNotFoundError('decode ClockPackage firmware first')
    out = root/'launcher/clock/src/tw'
    res, assets = out/'res', out/'assets'
    drawable = reset_generated_res(res, 'drawable-hdpi' if use_sduos else 'drawable-xhdpi')
    for folder in (assets,):
        folder.mkdir(parents=True, exist_ok=True)
        for old in folder.iterdir():
            if old.is_file():
                old.unlink()
    folders = sorted([p for p in (source/'res').iterdir() if p.is_dir() and p.name.startswith('drawable')],
                     key=lambda p: ({
                         'drawable-sw320dp-hdpi-v13': 0,
                         'drawable-sw320dp-v13': 1,
                         'drawable-hdpi-v4': 2,
                         'drawable-hdpi': 3,
                         'drawable-sw359dp-xhdpi-v13': 0,
                         'drawable-xhdpi-v4': 1,
                         'drawable-xhdpi': 2,
                         'drawable-nodpi': 3,
                     }.get(p.name, 10), p.name))
    chosen = {}
    for folder in folders:
        for path in sorted(folder.iterdir()):
            if path.suffix.lower() not in ('.png', '.jpg', '.jpeg'):
                continue
            key = path.name.removesuffix('.9.png').removesuffix('.png').removesuffix('.jpg').removesuffix('.jpeg')
            chosen.setdefault(key, path)
    for path in chosen.values():
        shutil.copyfile(path, drawable/('cp_'+path.name))
    # The location button is a selector, not a bitmap; preserve its exact original states.
    selectors = res/'drawable'
    selectors.mkdir(parents=True, exist_ok=True)
    for name in ('worldclock_current_button',):
        original = source/'res/drawable'/(name+'.xml')
        if original.is_file():
            text = re.sub(r'@drawable/([a-z0-9_]+)', r'@drawable/cp_\1', original.read_text())
            (selectors/('cp_'+name+'.xml')).write_text(text, encoding='utf-8')
        elif use_sduos:
            raise FileNotFoundError('original Clock selector missing: '+name)
    icons = sorted(source.glob('res/mipmap*/ic_launcher_clock.png'))
    # GT-S7562's ClockPackage uses drawable*/icon.png instead of a mipmap launcher icon.
    if not icons:
        icons = sorted(source.glob('res/drawable*/icon.png'))
    if not icons:
        raise FileNotFoundError('original Clock launcher icon missing (ic_launcher_clock.png or drawable/icon.png)')
    icon = max(icons, key=lambda p: Image.open(p).width)
    shutil.copyfile(icon, drawable/'cp_icon.png')
    # Classic TouchWiz widgets used by the S3/S Duos clock (switch, check box, tabs, list rows).
    framework = (firmware/'sduos/decoded/framework-res/res') if use_sduos else (firmware/'decoded/framework-res/res')
    if not framework.is_dir():
        raise FileNotFoundError('decode framework-res first')
    widget_names = {
        'tw_switch_bg_holo_dark': ('tw_switch_bg_holo_dark',),
        'tw_switch_bg_disabled_holo_dark': ('tw_switch_bg_disabled_holo_dark',),
        'tw_switch_bg_focused_holo_dark': ('tw_switch_bg_focused_holo_dark',),
        'tw_switch_thumb_holo_dark': ('tw_switch_thumb_holo_dark',),
        'tw_switch_thumb_activated_holo_dark': ('tw_switch_thumb_activated_holo_dark',),
        'tw_switch_thumb_pressed_holo_dark': ('tw_switch_thumb_pressed_holo_dark',),
        'tw_switch_thumb_disabled_holo_dark': ('tw_switch_thumb_disabled_holo_dark',),
        'tw_ic_audio_vol_holo_dark': ('tw_ic_audio_vol_holo_dark',),
        'tw_ic_audio_vol_mute_holo_dark': ('tw_ic_audio_vol_mute_holo_dark', 'tw_ic_audio_vol_holo_dark_dim'),
        'tw_ic_audio_vol_holo_dark_dim': ('tw_ic_audio_vol_holo_dark_dim',),
        'tw_switch_on_holo_dark': ('tw_switch_on_holo_dark', 'tw_switch_activation'),
        'tw_switch_off_holo_dark': ('tw_switch_off_holo_dark', 'tw_switch_disabled'),
        'tw_switch_activation_holo_dark': ('tw_switch_activation_holo_dark', 'tw_switch_activation'),
        'tw_switch_disabled_holo_dark': ('tw_switch_disabled_holo_dark', 'tw_switch_disabled'),
        'tw_numberpicker_up_normal_holo_dark': ('tw_numberpicker_up_normal_holo_dark', 'numberpicker_up_normal_holo_dark'),
        'tw_numberpicker_up_pressed_holo_dark': ('tw_numberpicker_up_pressed_holo_dark', 'numberpicker_up_pressed_holo_dark'),
        'tw_numberpicker_down_normal_holo_dark': ('tw_numberpicker_down_normal_holo_dark', 'numberpicker_down_normal_holo_dark'),
        'tw_numberpicker_down_pressed_holo_dark': ('tw_numberpicker_down_pressed_holo_dark', 'numberpicker_down_pressed_holo_dark'),
        'tw_numberpicker_selection_divider': ('numberpicker_selection_divider',),
        'tw_btn_check_on_holo_dark': ('tw_btn_check_on_holo_dark', 'btn_check_on'),
        'tw_btn_check_off_holo_dark': ('tw_btn_check_off_holo_dark', 'btn_check_off'),
        'tw_btn_check_on_pressed_holo_dark': ('tw_btn_check_on_pressed_holo_dark', 'btn_check_on_pressed'),
        'tw_btn_check_off_pressed_holo_dark': ('tw_btn_check_off_pressed_holo_dark', 'btn_check_off_pressed'),
        'tw_btn_check_on_focused_holo_dark': ('tw_btn_check_on_focused_holo_dark',),
        'tw_btn_check_off_focused_holo_dark': ('tw_btn_check_off_focused_holo_dark',),
        'tw_btn_check_on_disabled_holo_dark': ('tw_btn_check_on_disabled_holo_dark',),
        'tw_btn_check_off_disabled_holo_dark': ('tw_btn_check_off_disabled_holo_dark',),
        'tw_btn_check_on_disabled_focused_holo_dark': ('tw_btn_check_on_disabled_focused_holo_dark',),
        'tw_btn_check_off_disabled_focused_holo_dark': ('tw_btn_check_off_disabled_focused_holo_dark',),
        'tw_list_section_divider_holo_dark': ('tw_list_section_divider_holo_dark', 'list_section_divider_holo_dark'),
        'tw_list_divider_holo_dark': ('tw_list_divider_holo_dark', 'list_divider_holo_dark'),
        'tw_list_pressed_holo_dark': ('tw_list_pressed_holo_dark', 'list_pressed_holo_dark'),
        'tw_textfield_default_holo_dark': ('tw_textfield_default_holo_dark', 'textfield_default_holo_dark'),
        'tw_textfield_activated_holo_dark': ('tw_textfield_activated_holo_dark', 'textfield_activated_holo_dark'),
        'tw_scrubber_control_holo': ('tw_scrubber_control_holo', 'scrubber_control_normal_holo'),
        'tw_scrubber_control_pressed_holo': ('tw_scrubber_control_pressed_holo', 'scrubber_control_pressed_holo'),
        'tw_scrubber_track_holo_dark': ('tw_scrubber_track_holo_dark', 'scrubber_track_holo_dark'),
        'tw_progress_bg_holo_dark': ('tw_progress_bg_holo_dark', 'progress_bg_holo_dark'),
        'tw_progress_primary_holo_dark': ('tw_progress_primary_holo_dark', 'progress_primary_holo_dark'),
        'tw_divider_vertical_dark': ('tw_divider_vertical_dark', 'divider_vertical_dark'),
        'tw_action_bar_tab_bg_holo_dark': ('tw_action_bar_tab_bg_holo_dark', 'tw_action_bar_tab_bg_dark'),
        'tw_tab_selected_bar_holo': ('tw_tab_selected_bar_holo',),
        'tw_tab_unselected_bar_holo': ('tw_tab_unselected_bar_holo',),
        'tw_tab_selected_pressed_holo': ('tw_tab_selected_pressed_holo',),
        'tw_tab_unselected_pressed_holo': ('tw_tab_unselected_pressed_holo',),
        'tw_tab_divider_holo': ('tw_tab_divider_holo', 'tw_tab_divider_holo_dark'),
    }
    widget_dirs = ['drawable-sw320dp-hdpi-v13', 'drawable-hdpi-v4', 'drawable-nodpi-v4',
                   'drawable-sw360dp-hdpi-v13', 'drawable-xhdpi-v4']
    search_roots = [framework]
    if use_sduos:
        search_roots.insert(0, source/'res')
    def find_widget(candidates):
        for root_dir in search_roots:
            for directory in widget_dirs:
                for name in candidates:
                    for suffix in ('.9.png', '.png'):
                        candidate = root_dir/directory/(name+suffix)
                        if candidate.is_file():
                            return candidate
        return None
    for logical, candidates in widget_names.items():
        source_file = find_widget(candidates)
        if source_file is None:
            continue
        suffix = '.9.png' if source_file.name.endswith('.9.png') else '.png'
        shutil.copyfile(source_file, drawable/('cp_fw_'+logical+suffix))
    font_root = next((p for p in (firmware/'sduos/system/fonts', firmware/'system/fonts') if p.is_dir()), None)
    if font_root is None:
        raise FileNotFoundError('Roboto fonts missing')
    shutil.copyfile(font_root/'Roboto-Regular.ttf', assets/'Roboto-Regular.ttf')
    shutil.copyfile(font_root/'Roboto-Light.ttf', assets/'Roboto-Light.ttf')
    for path in (source/'assets/fonts').glob('*.ttf'):
        shutil.copyfile(path, assets/path.name)
    # The S Duos ClockPackage has no worldmap.png; retain the 2D map only for the older S3 source.
    atlas_path = source/'assets/worldmap.png'
    if atlas_path.is_file():
        atlas = Image.open(atlas_path).convert('RGB')
        world = atlas.crop((0, 0, atlas.width, atlas.height//2))
        mask = world.convert('L').point(lambda p: 255 if p > 0 else 0)
        land = Image.new('RGB', world.size, '#6990A5')
        ocean = Image.new('RGB', world.size, '#102735')
        ocean.paste(land, mask=mask)
        ocean.save(assets/'worldmap.png')
        ocean.save(res/'drawable-nodpi/cp_worldmap.png')
    tones = []
    alarm_roots = [firmware/'sduos/system/media/audio/alarms', firmware/'system/media/audio/alarms']
    for alarm_root in alarm_roots:
        if not alarm_root.is_dir():
            continue
        for path in sorted(alarm_root.glob('*.ogg')):
            key = 'clock_tone_'+resource_name(path)
            target = res/'raw'/(key+'.ogg')
            if not target.exists():
                shutil.copyfile(path, target)
                tones.append(dict(key=key, label=path.stem.replace('_', ' ')))
    def first_existing(*paths):
        return next((p for p in paths if p is not None and p.is_file()), None)
    legacy_alarm = firmware/'system/media/audio/alarms'
    legacy_ui = firmware/'system/media/audio/ui'
    sduos_alarm = firmware/'sduos/system/media/audio/alarms'
    sduos_ui = firmware/'sduos/system/media/audio/ui'
    default_alarm = first_existing(source/'res/raw/alarm.ogg', legacy_alarm/'Alarm_Classic.ogg')
    fixed = {
        'clock_alarm': default_alarm,
        'clock_briefing': first_existing(source/'res/raw/briefing_alarm_tone.ogg', default_alarm),
        'clock_tick': first_existing(sduos_alarm/'Ticktac.ogg', legacy_alarm/'Ticktac.ogg', default_alarm),
        'clock_smart_fairy': first_existing(sduos_ui/'Fairy_fountain.ogg', legacy_ui/'Fairy_fountain.ogg', default_alarm),
        'clock_smart_birds': first_existing(sduos_ui/'Birdsong_by_the_lake.ogg', legacy_ui/'Birdsong_by_the_lake.ogg', default_alarm),
        'clock_smart_mist': first_existing(sduos_ui/'Sparkling_mist.ogg', legacy_ui/'Sparkling_mist.ogg', default_alarm),
        'clock_smart_forest': first_existing(sduos_ui/'The_secret_forest.ogg', legacy_ui/'The_secret_forest.ogg', default_alarm),
        'clock_smart_serenity': first_existing(sduos_ui/'Serenity.ogg', legacy_ui/'Serenity.ogg', default_alarm),
        'clock_smart_rain': first_existing(sduos_ui/'Gentle_spring_rain.ogg', legacy_ui/'Gentle_spring_rain.ogg', default_alarm),
    }
    for key, path in fixed.items():
        if path is None:
            raise FileNotFoundError('no source tone available for '+key)
        shutil.copyfile(path, res/'raw'/(key+'.ogg'))
    tones.insert(0, dict(key='clock_alarm', label='Samsung-Weckton'))

    (assets/'tones.json').write_text(json.dumps(tones, ensure_ascii=False), encoding='utf-8')
    cities = []
    for line in Path('/usr/share/zoneinfo/zone1970.tab').read_text().splitlines():
        if not line or line.startswith('#'):
            continue
        country, coord, zone, *_ = line.split('\t')
        lat, lon = coordinates(coord)
        cities.append(dict(name=zone.rsplit('/', 1)[-1].replace('_', ' '), zone=zone,
                           lat=lat, lon=lon, country=country))

    (assets/'world_cities.json').write_text(json.dumps(cities, ensure_ascii=False), encoding='utf-8')
    result = dict(source_drawables=len(chosen), alarm_tones=len(tones), raw_sounds=len(list((res/'raw').glob('*.ogg'))),
                  cities=len(cities), private_output=str(out))
    print(json.dumps(result))
    return result


if __name__ == '__main__':
    generate(Path(__file__).resolve().parents[1])
