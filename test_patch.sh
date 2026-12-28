# Тестовый патч для Beta: колесо в режиме курсора крутит в обратную сторону.
# Запуск в Termux: bash test_patch.sh
# Подписывает ключом ~/km-sdk/patch.pem, исходник после сборки возвращает как был.
set -eo pipefail
cd "$(dirname "$0")"
[ "$(git branch --show-current)" = beta ] || { echo "Нужна ветка beta"; exit 1; }

F=src/com/km/mapper/Server.java
trap 'git checkout -- "$F"' EXIT
sed -i 's/py + clicks \* height \* 0\.15f/py - clicks * height * 0.15f/' "$F"
grep -q 'py - clicks \* height' "$F" || { echo "Строка прокрутки не найдена"; exit 1; }

CHANNEL=beta bash build.sh
P=$(bash make_patch.sh beta 1 | tail -1)
case "$P" in
  *'"signature": ""'*) echo "Патч не подписан, проверьте ~/km-sdk/patch.pem"; exit 1 ;;
  '"patch"'*) ;;
  *) echo "Патч не собрался"; exit 1 ;;
esac

printf '{\n  "versionCode": 10000,\n  "versionName": "1.0.0",\n  "apk": "https://github.com/blizov/typegod/releases",\n  %s\n}\n' "$P" > version.json
git add version.json patches/beta-1.jar
git commit -m "Beta: тестовый патч 1"
git push
echo "Патч 1 опубликован в beta"
