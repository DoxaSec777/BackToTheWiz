#!/usr/bin/env python3
"""Verify original S Duos resource keys in the real compiled private Clock APK."""
from pathlib import Path
import json,zipfile
ROOT=Path(__file__).resolve().parents[1]
def resource_key(path):return Path(path).stem.removesuffix('.9')
if __name__=='__main__':
    apk=ROOT/'launcher/clock/build/outputs/apk/debug/clock-debug.apk'
    original=ROOT/'firmware-work/sduos/decoded/ClockPackage/res'
    expected={'cp_'+resource_key(p) for p in original.rglob('flag_*.png')}
    assert len(expected)>1,'original flag inventory unavailable'
    required={'cp_worldclock_header_icon','cp_worldclock_current_button','cp_worldclock_icon_search','cp_nocity_normal_n_focus','cp_flag_null','cp_fw_tw_btn_check_off_disabled_holo_dark','cp_fw_tw_btn_check_on_disabled_holo_dark'}
    with zipfile.ZipFile(apk) as archive:
        keys={resource_key(n) for n in archive.namelist() if n.startswith('res/')}
    result=dict(original_flag_keys_including_null=len(expected),missing_flag_keys=sorted(expected-keys),missing_core_keys=sorted(required-keys))
    print(json.dumps(result,indent=2))
    assert not (expected|required)-keys,'required original Clock resources missing in compiled APK'
