# bash make_patch.sh stable|beta НОМЕР  (после build.sh, из той же версии APK)
set -e
CH=$1; N=$2; BASE=10000; SDK="$HOME/km-sdk"
[ "$CH" = beta ] && BR=beta || BR=main
mkdir -p patches
d8 --min-api 30 --lib "$SDK/android.jar" --classpath build/classes --output patches/$CH-$N.jar \
  build/classes/com/km/mapper/Server*.class
SIG=$( (printf '%s:%s:%s\n' $CH $BASE $N; cat patches/$CH-$N.jar) | openssl dgst -sha256 -sign "$SDK/patch.pem" | base64 | tr -d '\n')
echo "Добавьте в version.json ветки $BR:"
echo "\"patch\": {\"baseCode\": $BASE, \"number\": $N, \"url\": \"https://raw.githubusercontent.com/blizov/typegod/$BR/patches/$CH-$N.jar\", \"signature\": \"$SIG\"}"
