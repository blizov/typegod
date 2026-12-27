# TypeGod

Кеймаппер для Android: клавиатура и мышь по OTG превращаются в касания экрана.
Работает через [Shizuku](https://shizuku.rikka.app/), без root. Нужен Android 11 или новее.

## Возможности

- настройка раскладки поверх игры: кнопки, ходьба, стик, обзор мышью, макросы;
- сохранённые конфиги и тестовый полигон (вертикально и горизонтально);
- дизайны Liquid Glass, Material 3 Expressive и One UI.

## Сборка в Termux

```
bash build.sh
```

APK появится в `Download/TypeGod`.

Правила многих игр запрещают сторонний софт, дающий преимущество: аккаунт могут забанить.

## Сторонний код

Эффект стекла взят из [AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView)
(MIT, см. `LICENSE-liquidglass.txt`). Shizuku API скачивается при сборке.
