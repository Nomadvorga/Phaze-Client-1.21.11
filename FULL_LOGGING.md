# Полные логи — Minecraft 1.21.11

Порт финальной реализации v1.2 из коммитов `21d2f80` и `37d2cef`.
Эталон: зафиксированное дерево `Phaze-Client-1.21.4` на коммите
`474506db20ed5fd8248c3554636f45a07e200440`.

## Использование

Переключатель **Full Logs / Полные логи** находится в настройках клиента
(`Theme` в целевой версии) и по умолчанию выключен. Сохраняемый ключ остаётся
`modules.themes.settings["Full Logs"]`, независимо от локализованного заголовка GUI.
Каждое включение создаёт сессию в `<папка игры>/Phaze/logs`:

```text
full-summary-<дата>_<время>-<идентификатор>-000.log
```

Частые события объединяются в сводку с интервалом **1000 мс**. Внедрённые
probes передают числовые ID; счётчики принадлежат своему потоку. После прогрева
частый путь не создаёт строки/объекты и не захватывает общие блокировки.
При выключенных логах probe возвращается после чтения `session == null`,
до обращения к ThreadLocal или регистрации счётчиков. Семплирования каждого N-го
вызова нет: сводка считывает точные приращения без сброса счётчиков producer-потоков.
Фильтры модулей обновляются при переключении и раз в секунду, вне частого пути.

Ограничения памяти и диска:

- не более **512** уникальных агрегируемых записей за интервал;
- очередь writer — **1024** записи, ошибки имеют приоритет над трассировками;
- размер части — **4 МиБ**, с резервом под таблицу ID;
- retention — **16** управляемых частей нового формата по всем сессиям;
- удаляются только обычные файлы, совпадающие с точным шаблоном `full-summary-*`;
  старые `full-*`, произвольные файлы и symbolic links не удаляются.

При одновременном дренировании большого числа сессий открытые части защищены
от удаления. Поэтому временно частей может быть больше 16; после закрытия writer
retention снова приводит каталог к лимиту. Очереди не блокируют producer в ожидании
места. Потери явно отражаются как `LOG_BACKPRESSURE` или `LOG_AGGREGATION_LIMIT`.

Создание каталога, открытие файлов, ротация, retention, flush и close выполняются
writer-потоком. Переключатель выключения использует `stopAsync()`: отсоединяет сессию,
собирает последнюю сводку и будит writer, не ожидая дисковой записи. Немедленный
restart создаёт новую сессию со своими счётчиками. `stop()` предназначен для shutdown
и проверок: он ожидает дренирование вне lifecycle-монитора, до пяти секунд на writer.
Ошибка асинхронного открытия/записи выводится в обычную консоль и отключает writer.

Если значение уже сохранено, `FullLogBootstrap` читает выбранный профиль до
инициализации Minecraft. Учитываются `current_config.json`, резервные `.bak` и
`default.Phaze`, а выход выбранного пути за пределы `Phaze/configs` отклоняется.
Bootstrap не загружает `Main`, `Theme` или игровые классы и работает только на клиенте.

## Содержимое логов

- Время, номер записи, поток, категория, версии клиента/Minecraft/Java/ОС.
- История применения/пропуска миксинов: `APPLY_BEGIN`, `APPLIED_OK`, `SKIPPED`
  с причиной и количеством инструментированных методов. Завершённая ранняя история
  переносится при включении; её регистрация не захватывает lifecycle-монитор.
- `MIXIN_STATUS`: числовой `mixin`, `calls`, `RETURN_OK`, `errors`, вызванные методы
  и включённые функции. Если ожидаемый callback не вошёл и остаётся pending
  более интервала наблюдения, выводится `EXPECTED_CALLBACK_NOT_CALLED`.
  Отсутствие игровых действий само по себе ошибкой не считается.
- `FEATURE_CALL`: входы/возвраты реальных вызовов включённых функций из миксинов.
  Успешные вызовы выключенных функций подавляются; ошибки сохраняются.
- Удары, дистанция до сущности, предмет в руке, разрушение/использование блоков,
  использование предметов, действия со слотами и завершение использования.
- Раз в секунду: положение/скорость/поза игрока, углы, здоровье, голод, хотбар,
  предметы в руках и цель прицела.
- Игровые клавиши/мышь и отправка/приём пакетов: количество и примеры за интервал.
- Собственный GUI Phaze: компонент, настройка/модуль, координаты, кнопка,
  обработанный клик, отпускание, drag, scroll, клавиши; перемещения/масштаб HUD.
- Предупреждения/ошибки Log4j, сетевые и необработанные исключения, стеки с причинами,
  исключения в существующих catch/throw участках инструментированных методов,
  отчёт Minecraft о краше.

GUI mixin нацелен только на собственные компоненты Phaze. Ванильные кнопки не
получают диагностические GUI handlers; инвентарь продолжает учитываться как gameplay.
`RETURN_OK` означает локальный возврат метода, а не подтверждение урона сервером.
Полный перехват всех исключений JVM не выполняется. Логи содержат координаты,
UUID и значения настроек. Принудительное завершение процесса может потерять буфер.

В конце каждой части находится таблица расшифровки:

```text
[MIXIN_IDS] BEGIN
1 - vorga.phazeclient.mixins.SomeMixin
[MIXIN_IDS] END
```

ID стабильны в пределах процесса, включая выключение/restart. Изменённая таблица
также checkpoint-ится во время работы. Если поздняя регистрация увеличила таблицу
и она больше не помещается в текущую часть, writer завершает её с зарезервированной
таблицей и открывает следующую часть для новых ID.

## Адаптация к API 1.21.11

Сигнатуры проверены `javap` и ASM по фактическому named JAR Yarn
`1.21.11+build.6`, а не скопированы из прежней версии:

| Место | Целевая сигнатура/изменение |
| --- | --- |
| Keyboard | `onKey(long, int action, KeyInput)`; `key()`, `scancode()`, `modifiers()` |
| Mouse | `onMouseButton(long, MouseInput, int action)`; `button()`, `modifiers()` |
| Mouse scroll | `onMouseScroll(long, double, double)` |
| ClientConnection send | `send(Packet, ChannelFutureListener, boolean)` вместо `PacketCallbacks` |
| ClientConnection receive | static `handlePacket(Packet, PacketListener)` |
| GameRenderer | `updateCrosshairTarget(float)`; `render(RenderTickCounter, boolean)` |
| InGameHud | `render(DrawContext, RenderTickCounter)` |
| Runtime | `Entity.getEntityPos()`, `PlayerInventory.getSelectedSlot()` |
| Клиентский тест | `Theme` и `ButtonWidget.onPress(AbstractInput)` с `KeyInput` |

Все interaction selectors, crash hook и callback staticness также проверяются
`FullLogChecks`. GUI/HUD mixins используют `remap=false`, optional `require=0`
для методов, определённых лишь частью собственных target-классов.
Условия optional-mod gating в `PhazeMixinPlugin` сохранены:
Sodium, Iris, Sodium Extra, Exordium, Reese's и Screencopy.
Регистрации удалённой в v1.2 расширенной цветокоррекции исключены.

## Интеграция в 1.21.11

Main/Module/Setting hooks, настройка Theme, preLaunch, test entrypoint и все
восемь FullLogging mixins зарегистрированы в общем дереве. Ниже зафиксирован
контракт интеграции для последующих изменений; регистрации не следует дублировать.

### Main / ClientMain

После регистрации модулей и `configManager.loadCurrentConfig()` в `Main`:

```java
vorga.phazeclient.api.system.logging.FullLogRuntime.setEnabled(
        Theme.getInstance().fullLogs.isValue());
net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
        vorga.phazeclient.api.system.logging.FullLogRuntime::tick);
```

При штатном завершении клиента зарегистрирован один обработчик:

```java
net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(
        client -> vorga.phazeclient.api.system.logging.FullLog.stop());
```

Отдельный повторный старт/тик в `ClientMain` не нужен. Bootstrap покрывает ранний
запуск, а Main после загрузки конфига сверяет итоговое значение настройки.

### Module / Setting / Theme

В `Module.notifyStateChange()` до существующего global listener и при
фактической смене состояния через `setStateSilent()` вызывается:

```java
if (vorga.phazeclient.api.system.logging.FullLog.isEnabled()) {
    vorga.phazeclient.api.system.logging.FullLogRuntime.moduleChanged(this);
}
```

В `Setting.notifyChange()` до существующего global listener:

```java
if (vorga.phazeclient.api.system.logging.FullLog.isEnabled()) {
    vorga.phazeclient.api.system.logging.FullLogRuntime.settingChanged(this);
}
```

В целевом `Theme` зарегистрирован `BooleanSetting fullLogs` с raw name
`"Full Logs"`, default `false`, `.onChange(FullLogRuntime::setEnabled)`,
`setFullWidth(true)` и включить в `setup(...)`. Не менять сохраняемый identifier
`themes`. Переводы названия и описания зарегистрированы в Lang.

### Production/test manifests и Gradle

В `src/main/resources/fabric.mod.json`, `entrypoints.preLaunch`:

```json
"vorga.phazeclient.api.system.logging.FullLogBootstrap"
```

В **client**-массиве `src/main/resources/phaze.mixins.json` зарегистрированы:

```json
"FullLoggingClientMixin",
"FullLoggingConnectionMixin",
"FullLoggingCrosshairMixin",
"FullLoggingGuiMixin",
"FullLoggingHudMixin",
"FullLoggingInputMixin",
"FullLoggingInteractionMixin",
"FullLoggingMouseMixin"
```

В `src/test/resources/fabric.mod.json`, `entrypoints.fabric-client-gametest`:

```json
"vorga.phazeclient.api.system.logging.FullLoggingClientTest"
```

Имеющийся автопоиск `*Checks.java` создаёт задачу **`verifyFullLog`** — без `s`.
В текущем `build.gradle` уже есть `runFullLogsSmoke`, фильтр `-PfullLogsOnly`,
отдельный `build/full-logs-client-test` и изоляция APPDATA/user.home.
Новые зависимости logging не требуются.

### GUI hooks

Сохранить собственные `SCREEN_CLICK/RELEASE/DRAG/SCROLL` hooks в `MenuScreen`
и `MainMenuScreen`. Любое вычисление detail (`"button=" + ...`, строки delta/label)
помещать **внутрь** `if (FullLog.isEnabled())`, чтобы off-path не форматировал строки.
Screen hooks и собственные handlers `FullLoggingGuiMixin` защищены этим guard.

Для `MainMenuButtonWidget.onPress(AbstractInput input)` требуется событие
`BUTTON_PRESS` с `label=` и координатами до `super.onPress(input)`, также под guard.
Этот hook в общем дереве уже есть; он нужен клиентскому smoke-тесту.

### Расширение verifyMixinTargets

`src/portVerification/java/vorga/phazeclient/test/MixinTargetChecks.java`,
метод `audit`, учитывает multi-target `FullLoggingGuiMixin` и
`FullLoggingHudMixin`, где `@Inject(require=0)` намеренно допускает отсутствие
конкретного override у отдельного класса. Проверка сохраняет следующие ограничения:

1. Для multi-target `@Inject` с **явным** `require=0` разрешить пустой `selected`
   у отдельного target; не ослаблять обязательные vanilla selectors.
2. Для каждого такого handler/selector накопить совпадения по всем доступным
   target-классам и потребовать хотя бы одно реальное объявление метода в их
   объединении. Не скрывать опечатку, отсутствующую сразу во всех targets.
3. Проверять descriptor/callback, staticness и `@At` для каждого реально найденного
   метода. Отсутствующие собственные Phaze targets должны оставаться ошибками.

Обход через удаление FullLogging mixins из регистрации или отключение verifier
не требуется. Дополнительно `FullLogChecks.mixinTargets` проверяет
объявленные методы, descriptors, callback types/staticness по всем восьми
mixins и требует хотя бы одно совпадение каждого optional selector.

## Проверки

Изолированные проверки выполнены **2 декабря 2026 года**. Затем общая сборка
`build`, `verifyMixinTargets` и настоящий клиентский `runFullLogsSmoke`
завершились успешно.

Компиляция: Eclipse Temurin **21.0.11**, `javac --release 21 -proc:none`,
21 source-файл (20 файлов logging и существующий `HeadlessMinecraftChecks`),
фактический named Minecraft JAR и cached зависимости. Выполнение: Java 21,
`-Xverify:all`, Fabric package-access helper, отдельный временный каталог.
Для зависимостей изолированной проверки использовались классы проекта;
общая сборка отдельно проверила интеграцию со всеми модулями.

Результат: **PASS**, `ISOLATED_FULL_LOG_CHECKS=PASS sources=21`.

- **213** совпадений injection selectors/callbacks и **2** render descriptors.
- После прогрева **200 000** выключенных numeric probes: **0 allocated bytes**;
  отдельно проверено отсутствие ожидания lifecycle/registration locks.
- Idle writer close: **0 мс** в последнем запуске.
- Точные **200 000** ENTER/RETURN счётчиков от четырёх concurrent producers,
  snapshots во время работы, pending callback watchdog и сброс feature gates.
- Асинхронное открытие, disable до открытия, stop при заблокированном writer,
  немедленный restart и **20** restart-циклов при четырёх работающих producers.
- Ротация/UTF-8, cross-session и concurrent retention, приоритет ошибки,
  точный учёт всех 40 000 queued/dropped записей, предел 512 pending.
- Трансформированный fixture исполняется JVM без пересчёта frames: ветвления,
  int/long/double/reference returns, feature calls, catch/throw, повторная
  instrumentation и невмешательство в посторонние методы.
- Saved preference/backup/path containment, значения настроек и таблица ID
  в каждой части, включая рост таблицы на границе размера.
- Нагрузка 100 000 render calls + packets + repeated errors дала **2424 байта**
  в последнем запуске; размер зависит от числа прошедших интервалов и метаданных.

`FullLoggingClientTest` прошёл в настоящем клиенте Minecraft 1.21.11:
проверены переключатель, GUI/gameplay/network hooks и записи сводок.
Максимальное время выключения в этом запуске — **0,923 мс**.
Это измерение переключателя, а не FPS/GPU-тест. Для повторения:

```powershell
.\gradlew.bat verifyFullLog verifyMixinTargets verifyConfigPersistence verifyMenuLocalization
.\gradlew.bat runFullLogsSmoke -PfullLogsOnly
```

Клиентский smoke проверяет реальную настройку/CheckboxComponent, кнопку меню,
HUD transform, gameplay/network, mixin summaries/таблицы, исключения,
отсутствие vanilla GUI click logs и disable через настоящий checkbox <250 мс.
Для проверки saved preLaunch дополнительно перезапустить тот же изолированный
профиль с сохранённым `Full Logs=true`.
