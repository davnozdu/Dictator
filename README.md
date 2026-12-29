<p align="center"><img src="app/src/main/ic_app_icon-playstore.png" width="104" alt=""></p>

# Dictator

Личная сборка клавиатуры [Dictate Keyboard](https://github.com/DevEmperor/DictateKeyboard) для Android: диктовка и набор на русском, английском и чешском, без всего лишнего.

Это изменённая версия. Автор Dictate Keyboard, DevEmperor, к ней отношения не имеет. Если вам нужна полная клавиатура, [купите оригинал](https://play.google.com/store/apps/details?id=net.devemperor.dictate): так вы поддержите его работу.

## Чем отличается

- своё имя, пакет `io.github.davnozdu.dictator` и иконка, поэтому ставится рядом с Dictate;
- убраны Dictate Cloud и покупки, приложение для часов, GIF, стикеры, сканер текста, офлайн-переводчик, тур «Что нового», просьбы об оценке и пожертвовании;
- нет закрытых библиотек Google: Play Billing, ML Kit, Wearable;
- только русский, английский и чешский: интерфейс, раскладки, словари и модели;
- только 64-битные ARM-телефоны;
- модель GigaAM-Dev, которая знает названия программ и инструментов, в своём движке на C: 11 секунд речи распознаются за 0,27 с, а модель открывается за 5 мс (замер на Snapdragon 8 Elite Gen 5).

Что ещё в планах: [docs/dictator-plan.md](docs/dictator-plan.md).

## Сборка

Собирает GitHub Actions: `.github/workflows/build.yml`. Готовый APK лежит в артефактах запуска, а для тегов `v*` в релизах.

## Обновления из Dictate

Ветка `main` повторяет репозиторий автора, вся работа идёт в `dictator`:

```bash
git fetch upstream && git merge upstream/main
```

## Лицензия

[Apache License 2.0](LICENSE), как у Dictate Keyboard и [FlorisBoard](https://github.com/florisboard/florisboard), см. [NOTICE](NOTICE) и [CREDITS.md](CREDITS.md).
