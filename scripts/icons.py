#!/usr/bin/env python3
"""Zamienia ikony Material Symbols (Apache-2.0) z pakietu npm @material-symbols/svg-500 na VectorDrawable.

Użycie: scripts/icons.py <katalog z plikami svg>
"""
import pathlib
import re
import sys

ICONS = """
dashboard dashboard-fill gamepad gamepad-fill apps apps-fill folder folder-fill build build-fill settings tv-fill
photo_camera videocam cleaning_services history replay theaters bug_report arrow_back keyboard_arrow_up
keyboard_arrow_down keyboard_arrow_left keyboard_arrow_right home-fill power_settings_new volume_up volume_down
volume_off play_pause fast_forward fast_rewind skip_next skip_previous keyboard mouse touch_app content_paste
content_copy search close check add more_vert delete edit share download upload shield verified_user-fill warning error
info refresh terminal memory speed thermostat hard_drive wifi lan lock drive_file_move create_new_folder archive
unarchive tag undo settings_backup_restore fullscreen menu widgets rocket_launch block visibility star star-fill stop pause
sort filter_list select_all open_in_new save description image movie music_note android schedule dns bedtime wallpaper
palette language radar key chevron_right backspace keyboard_return send monitor_heart hd input play_arrow bolt tune
cast link_off sync live_tv pin code restart_alt checklist password fiber_manual_record-fill mic
""".split()

source = pathlib.Path(sys.argv[1])
target = pathlib.Path(__file__).parent.parent / "core/designsystem/src/main/res/drawable"
for name in ICONS:
    svg = (source / f"{name}.svg").read_text()
    paths = re.findall(r'<path d="([^"]+)"', svg)
    assert 'viewBox="0 -960 960 960"' in svg and paths, name
    body = "".join(f'\n        <path android:fillColor="#FF000000" android:pathData="{p}" />' for p in paths)
    mirrored = '\n    android:autoMirrored="true"' if name in ("arrow_back", "chevron_right", "send", "keyboard_return", "backspace") else ""
    # Symbol play_pause wypełnia tylko pół pola, więc obok innych klawiszy pilota wyglądał na mniejszy.
    enlarged = ' android:pivotX="480" android:pivotY="-480" android:scaleX="1.3" android:scaleY="1.3"' if name == "play_pause" else ""
    (target / f"ic_{name.replace('-', '_')}.xml").write_text(f'''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"{mirrored}
    android:viewportWidth="960"
    android:viewportHeight="960">
    <group android:translateY="960"{enlarged}>{body}
    </group>
</vector>
''')
