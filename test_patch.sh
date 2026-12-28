# Тестовый патч для Beta: меняет надпись о запуске сервера.
# Запуск в Termux: bash test_patch.sh
# Подписывает ключом ~/km-sdk/patch.pem, исходник после сборки возвращает как был.
set -eo pipefail
cd "$(dirname "$0")"
[ "$(git branch --show-current)" = beta ] || { echo "Нужна ветка beta"; exit 1; }

F=src/com/km/mapper/Server.java
trap 'git checkout -- "$F"' EXIT
sed -i 's/"Сервер запущен\. L/"ПАТЧ РАБОТАЕТ! Сервер запущен. L/' "$F"
grep -q 'ПАТЧ РАБОТАЕТ' "$F" || { echo "Строка с надписью не найдена"; exit 1; }

N=$(sed -n 's/.*"number": *\([0-9]*\).*/\1/p' version.json)
N=$((${N:-0} + 1))

CHANNEL=beta bash build.sh
P=$(bash make_patch.sh beta "$N" | tail -1)
case "$P" in
  *'"signature": ""'*) echo "Патч не подписан, проверьте ~/km-sdk/patch.pem"; exit 1 ;;
  '"patch"'*) ;;
  *) echo "Патч не собрался"; exit 1 ;;
esac

printf '{\n  "versionCode": 10000,\n  "versionName": "1.0.0",\n  "apk": "https://github.com/blizov/typegod/releases",\n  %s\n}\n' "$P" > version.json
git add version.json "patches/beta-$N.jar"
git commit -m "Beta: тестовый патч $N"
git push
echo "Патч $N опубликован в beta"
