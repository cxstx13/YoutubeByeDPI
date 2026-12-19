#!/bin/bash
set -e
cd "$(dirname "$0")"
cp YouTubeByeDPI-1.0.0.mpp work/merged.jar
javac -proc:none -cp "$TOOLS/desktop.jar:work/merged.jar" -d work Smoke.java
java -cp "$TOOLS/desktop.jar:work/merged.jar:work" Smoke
python3 -c 'import json; d=json.load(open("work/resolved-defaults.json"))["youtube"]; assert d==json.load(open("cxstx.json")) and d["settings_name"]=="DEFAULT" and d["patches_update_notice"]=="off" and not d["vot_enabled"] and not d["yandex_vot_enabled"] and "yandex_vot_oauth_token" not in d'
java -jar "$TOOLS/desktop.jar" list-patches --patches YouTubeByeDPI-1.0.0.mpp -f com.google.android.youtube -x -v --out work/check.txt
grep -A7 'Name: ByeDPI' work/check.txt
