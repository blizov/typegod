# Тестовый патч для Beta: меняет надпись о запуске сервера. Запуск: bash test_patch.sh
set -eo pipefail
cd "$(dirname "$0")"
[ "$(git branch --show-current)" = beta ] || { echo "Нужна ветка beta"; exit 1; }
F=src/com/km/mapper/Server.java
trap 'git checkout -- "$F"' EXIT
sed -i 's/"Сервер запущен\. L/"ПАТЧ РАБОТАЕТ! Сервер запущен. L/' "$F"
grep -q 'ПАТЧ РАБОТАЕТ' "$F" || { echo "Строка не найдена"; exit 1; }
N=$(sed -n 's/.*"number": *\([0-9]*\).*/\1/p' version.json)
N=$((${N:-0} + 1))
CHANNEL=beta bash build.sh
P=$(bash make_patch.sh beta "$N" | tail -1)
case "$P" in
  *'"signature": ""'*) echo "Патч не подписан"; exit 1 ;;
  '"patch"'*) ;;
  *) echo "Патч не собрался"; exit 1 ;;
esac
V=$(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
C=$(sed -n 's/.*versionCode="\([0-9]*\)".*/\1/p' AndroidManifest.xml)
printf '{\n  "versionCode": %s,\n  "versionName": "%s",\n  "apk": "https://github.com/blizov/typegod/releases",\n  %s\n}\n' "$C" "$V" "$P" > version.json
git add version.json "patches/beta-$N.jar"
git commit -m "Beta: тестовый патч $N"
git push
