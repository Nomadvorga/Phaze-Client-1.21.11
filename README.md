# Phaze Client — Minecraft 1.21.11

Перенос v1.2 из `Phaze-Client-1.21.4` (`474506db`, 30 ноября 2026)
с сохранением API рендера 1.21.11.
Java 21; версии Minecraft, Yarn и Fabric задаются в `gradle.properties`.
Старые скомпилированные миксины из 1.21.4 в JAR не накладываются.

Состав переноса и результаты проверок: [PORT_V1_2.md](PORT_V1_2.md).

## Проверки

Для компиляции интеграции Sodium сборка ищет JAR 0.8.14/0.8.15 для 1.21.11
в локальном экземпляре PrismLauncher. Путь можно задать явно:
`-PsodiumCompileJar="D:/path/to/sodium.jar"`. Эта зависимость используется
только при компиляции и не включается в готовый мод.

```powershell
.\gradlew.bat build --no-daemon
.\gradlew.bat verifyMixinTargets --no-daemon
.\gradlew.bat runPortSmoke --no-daemon
.\gradlew.bat runPackPreviewSmoke --no-daemon
```

`build` проверяет подпись и соответствие каталога модулей, ресурсы,
CPU-регрессии и ссылки зарегистрированных миксинов на байткод 1.21.11.
`runPortSmoke` запускает настоящий клиент: меню, тестовый одиночный мир,
инвентарь, третье лицо, косметику и перезагрузку ресурсов.
Мир, конфиги и снимки этого запуска находятся в `build/port-smoke-client`,
а `APPDATA`/`user.home` изолированы от обычной установки игрока.
`runPackPreviewSmoke` без флагов фильтрации запускает полную клиентскую
регрессию, включая смешанный GUI-рендер, HUD, настройки и новые функции v1.2.

Для отдельных клиентских сценариев:

```powershell
.\gradlew.bat runStartupCacheSmoke -PstartupCacheOnly --no-daemon
.\gradlew.bat runHotbarSelectionSmoke -PhotbarSelectionOnly --no-daemon
.\gradlew.bat runDiscordRpcSmoke -PdiscordRpcOnly --no-daemon
.\gradlew.bat runColorCorrectionSmoke -PcolorCorrectionOnly --no-daemon
.\gradlew.bat runFullLogsSmoke -PfullLogsOnly --no-daemon
.\gradlew.bat runPackPreviewSmoke -PnativeGuiStreamOnly --no-daemon
.\gradlew.bat runPackPreviewSmoke -ProundedOutlineOnly --no-daemon
.\gradlew.bat runPackPreviewSmoke -PguiVisualOnly --no-daemon
.\gradlew.bat runHudEditorSmoke -PhudEditorOnly --no-daemon
.\gradlew.bat runPackPreviewSmoke -PcosmeticsPreviewOnly --no-daemon
```

Эти запуски также используют отдельные каталоги в `build`.
Готовый мод: `build/libs/PhazeClient-v1.2.jar`.

Для офлайн-проверки необязательных миксинов можно передать папку JAR:

```powershell
.\gradlew.bat verifyMixinTargets -PportOptionalClasspath="D:/path/to/compat-jars"
```

Отчёт: `build/reports/port/mixin-targets.txt`. Отсутствующие необязательные
моды перечисляются отдельно: их совместимость не считается проверенной.
`-PportCompatMods="D:/path/to/compat-jars"` подключает моды к тестовому запуску,
не упаковывая их в Phaze. Версии этих JAR должны поддерживать используемые
Fabric Loader и Loom.

Успешная сборка/проверка байткода не доказывает визуальное совпадение или рост FPS.
Нужны отдельные проверки с Sodium/Iris, shaderpack, Exordium/ImmediatelyFast,
разными GUI Scale, фонами HUD и большими координатами. Сравнивайте frametime
в одинаковой сцене с выключенными Fake FPS и VSync.

```powershell
.\gradlew.bat runGuiBench -PguiBenchOnly --no-daemon
.\gradlew.bat runGuiBench -PguiBenchOnly -PguiBenchWorld --no-daemon
```

Первый сценарий измеряет меню, второй — кадр в тестовом мире при 1920×1080.
Результаты CPU/GPU и медианы времени кадра печатаются в консоль;
показатель offscreen-рендера нельзя считать FPS обычной игровой сессии.
Сравнивайте старую и новую сборки последовательно на одной машине.

Отдельный стенд 18 HUD-профилей измеряет интервалы обычных кадров;
команды, проверка исходных профилей и ограничения описаны в
[HUD_EFFECTS_BENCHMARK.md](src/test/HUD_EFFECTS_BENCHMARK.md).
Стенд 17 мировых нагрузок описан в
[WORLD_RENDER_BENCHMARK.md](src/test/WORLD_RENDER_BENCHMARK.md).
Эти тесты запускаются отдельно от полной регрессии и ничего не записывают
в обычные конфиги PrismLauncher. Диагностика выполняется после замера кадров.
