# Changelog / История изменений

Changes are recorded by app version; GitHub Releases provide the signed APK and build number. A listed change does not certify device compatibility. See [Roadmap](ROADMAP.md) and [Releases](https://github.com/josywtf-gif/AIScaler/releases).

## 0.9.133 — кнопка «Назад» и снижение лишней работы GPU
- Открытая панель по-прежнему закрывается кнопкой «Назад»; закрытая панель больше не поглощает ввод. Физические события Back и жест Back перенаправляются на виртуальный игровой дисплей. Выход из игры через «Прекратить» сохранён.
- Fence/flush асинхронного захвата выполняется только при реальном чтении исходной текстуры; защита записей staging и диагностических чтений сохранена.
- Эквивалентный линейный high-pass стандартного качества использует один расчёт яркости вместо пяти. Ступени качества, ReShade, точность, порядок фаз LSFG и целевые 60 FPS сохранены.
- Добавлен тест маршрутизации Back и владения исходной текстурой. Реальная доставка ввода, температура и плавность требуют аппаратной проверки.

## 0.9.132 — снижение лишней работы вывода
- Убран выбор алгоритма и рабочий FSR1-конвейер: только стандартный одноходовый шейдер, ползунок 0–5, прежние значения Normal округляются к ближайшей ступени. Размер буфера вывода равен захвату; ReShade сохранён.
- Геометрия и матрица растяжения пересчитываются только при смене размеров или режима.
- LSFG, порядок вывода, захват и ReShade сохранены; FSR1 больше не выполняется.
- В меню захвата оставлены 480p, 540p, 600p и 720p. Старые настройки 360p → 480p, 1080p → 720p.
- Добавлены тесты политики кэша и миграции разрешений. Эффект на нагрев требует аппаратного замера.

## 0.9.131 — восстановление стабильного игрового режима
- Возвращены создание VirtualDisplay, частота источника, переключение LSFG и покадровый callback из 0.9.129; убран экспериментальный запрос 30 Гц. Контракт AIDL восстановлен, версия службы Shizuku увеличена для корректного обновления.
- Точность по умолчанию вновь 75%; явно сохранённые значения остаются прежними.
- Исключены дублирующие ежесекундные обновления HUD, повторная запись нулевого FPS и форматирование отключённых GPU/quality метрик. Сохранено уменьшение затрат на диагностические строки LSFG без изменения фаз, добавлен регрессионный тест.
- GPU-копирование, качество, ReShade, целевой FPS, синхронизация и тепловая защита не изменены. Эффект на температуру и плавность требует проверки на устройстве.

## 0.9.130 — энергоэффективный запуск игры
- Android 14+: запрос 30 Гц для отдельного игрового VirtualDisplay при запуске с LSFG; физический вывод до 60 FPS. На несовместимых прошивках сохранён прежний путь. Частота источника применяется при создании дисплея; переключение LSFG в сеансе не пересоздаёт игру.
- В лог записываются запрос и результат настройки частоты, фактическая частота виртуального дисплея и логическое разрешение. Это не гарантирует 30 FPS или внутреннее разрешение 3D-рендера игры.
- Точность LSFG по умолчанию 50% для снижения стоимости оптического потока; сохранённые значения и алгоритмы не меняются. Убраны чтения настроек на каждом vsync и сборка строки LSFG при выключенном логе.
- Системные настройки игры и физического дисплея вне текущего сеанса не изменяются. Фактический выигрыш в температуре требует аппаратных тестов.

## 0.9.129 — насыщенность ReShade и снижение фоновой нагрузки
- Покадровые EGL-измерения отключены, если скрыта статистика FPS и выключена диагностика.
- Усилена адаптивная насыщенность ReShade без дополнительных проходов, выборок и буферов; защита цветового диапазона сохранена.
- LSFG, захват и алгоритмы масштабирования не изменены. Влияние на температуру требует замеров на устройстве.

## 0.9.128 — всплывающие меню и облегчённый вывод
- Меню разрешения и качества поверх панели без перестройки и прокрутки содержимого; выбор, тап снаружи и Back закрывают меню. При нехватке места список открывается вверх или прокручивается.
- Прямоугольная кнопка режима качества в стиле кнопки разрешения, независимые значения ползунка сохранены.
- Вкладка шейдеров заменена переключателем ReShade над насыщенностью: плавная SDR тональная кривая, адаптивное усиление умеренных цветов, защита диапазона RGB. Без дополнительных проходов, выборок или буферов; обычная насыщенность временно блокируется и возвращается при выключении. Старые пресеты не активируются.
- При нулевом качестве используется специализированный нейтральный шейдер, сохраняющий насыщенность и цветокоррекцию; LSFG и активные фильтры не изменены. Влияние на нагрев требует замеров на устройстве.

## 0.9.127 — интерфейс, 1080p и независимое качество FSR1
- Одинаковые компактные правые кнопки разрешения и GPU, прямые углы, стандартные цвета панели, раскрытие непосредственно под кнопкой.
- Добавлен режим захвата и вывода 1080p с сохранением пропорций и ограничения длинной стороны 2560 пикселей; применяется после перезапуска игры. Значение по умолчанию остаётся 720p.
- Разрешение цифрами слева от кнопки перехвата; одинаковый размер. Качество: Обычное и FSR1, один ползунок 0–100%, отдельное сохранение процентов, 0 — без фильтра. Старый Mali переводится в Обычное; FSR1 начинается с 0.
- Восстановлены отдельные EASU и RCAS из прежней MIT-реализации. FSR1 повышает только разрешение вывода до 1080p/физического экрана, не меняет захват и LSFG. Обычный шейдер и прежние контрольные значения сохранены. Требуется аппаратная проверка FPS/нагрева.

## 0.9.126 — единый ползунок качества
- Убран отдельный тумблер качества; 0 отключает фильтр, 1–5 сохраняют уровни обоих алгоритмов.
- Старое выключенное состояние переносится в 0, включённое — в сохранённый уровень. Новые и сброшенные настройки начинают с 0.
- Шейдеры, разрешения, насыщенность, LSFG и VSYNC не изменены.

## 0.9.125 — выбор GPU-фильтра и разрешения
- 360p и 480p в выпадающем меню разрешения; прежние 540/600/720 и геометрия сессии сохранены.
- Adreno (по умолчанию) и Mali и другие: общий переключатель качества и пять уровней. Верхние уровни текущего Adreno-фильтра усилены; универсальный GLSL-фильтр отдельно защищает плавные границы и локальный цветовой диапазон.
- Один финальный GPU-проход; LSFG, VSYNC и синхронизация не изменены. Требуются аппаратные тесты на всех новых разрешениях и GPU.

## 0.9.124 — компактные настройки и полноэкранное растягивание
- Краткие подписи LSFG и диагностики, сохранены сведения о лицензиях и кадрах в глубоком логе.
- Включённый тумблер растягивает центральную область 16:9 широкого горизонтального источника на экран только в финальном проходе. Касания используют ту же область. Выключенный режим сохраняет полный источник и пропорции; портретный и неширокий источники не обрезаются.
- Без анализа пикселей, дополнительных GPU-проходов, изменения захвата, LSFG или VSYNC. Нужна проверка на устройстве.

## 0.9.123 — оптимизация копирования оригиналов LSFG
- Для синхронного GPU-only захвата с единичной матрицей staging RGBA8 копируется в независимый оригинал LSFG точным blit 1:1 вместо полноразмерного шейдерного прохода. При несовместимом FBO/GL-ошибке остаётся прежний шейдер; CPU/shared/cropped пути не изменены.
- Сохранены очереди, временные метки, staging/Vulkan fences, защита сцены, точность, SGSR1 и цель 60 FPS. Добавлены отдельные счётчики lsfg_source_blits/lsfg_source_shader_copies.
- Лог 0.9.122: после 10 с средний полезный FPS 59.7, пики входного интервала до 149.9 мс и LSFG job до 34.4 мс. Физические разрывы захвата не маскируются; эффект на нагрев требует аппаратного A/B теста.

## 0.9.122 — восстановление плавности и уменьшение лишних GL-вызовов
- После разрыва захвата готовая проверенная фаза может выйти раньше, если уже есть следующий оригинал в FIFO; обычное расписание и предел ожидания сохранены.
- Не обновляется staging fence на тиках, где выводится внутренний кадр LSFG и нет захвата или чтения staging. Защита всех реальных чтений/записей, Vulkan/AHB fences и retirement сохранены.
- Центральная проверка сцены требует подтверждения 3 из 5 точек вместо одной, чтобы мелкая движущаяся деталь не отключала интерполяцию. Защита больших изменений/резкой смены сцены сохранена.
- Подготовленный RGBA8 оригинал переносится в Vulkan AHB точным blit 1:1 без повторной отрисовки текстурным шейдером; при GL-ошибке остаётся прежний путь. Добавлены счётчики blit/fallback, lazy-компиляция неиспользуемого диагностического tile shader и кеширование copy uniforms. Точность, SGSR1 и VSYNC 60 не изменены.
- Устранение физических разрывов входного потока и снижение температуры требуют аппаратного A/B теста с отключенной глубокой диагностикой.

## 0.9.121 — стабильный VSYNC и фиксированная цель 60 FPS
- Убраны цели 45/90/120 FPS; при включении LSFG цель 60, старые значения цели удаляются. Точность и тумблер сохранены.
- При равной/кратной частоте дисплея планирование привязано к реальным VSYNC без накопления ошибки номинального периода; добавлены длительные тесты 59.9/60/120 Гц.
- Гистерезис около нативной частоты предотвращает лишние Vulkan history jobs; опрос scene query выполняется только после готовности Vulkan, с сохранением проверки перед выводом. SGSR1, AHB fences, шейдеры и выбранная точность не изменены.
- Аппаратная проверка полезного FPS, нагрева, артефактов и исходных PTS-разрывов обязательна; глубокий лог не является чистым измерением мощности.

## 0.9.113 — прямой вывод LSFG и адаптивные 60/90/120 FPS
- Один активный набор фаз, один mailbox последнего оригинала, три GLES-текстуры только для реальных кадров. Удалены многослотовая PTS-очередь, catch-up и blit синтетических кадров. SGSR1 читает Vulkan AHB непосредственно после завершения worker; EGL fence защищает повторное использование. Фазы выдаются до B, просроченные пропускаются без ожидания; у x3/x4 сохраняются оставшиеся фазы с исходными коэффициентами интерполяции.
- Убраны отдельный ограничитель и ползунок FPS. Кнопки 60/90/120, адаптация числа фаз, запрос режима дисплея и частоты Surface; старые значения мигрируют. Нативная частота, уже достигающая цели, не требует лишней интерполяции.
- Линейное разрешение оптического потока уменьшено вдвое при сохранении семи ненулевых mip-уровней. Сохранены оригинальные шейдеры 3.1, проверка Vulkan/EGL, тепловой guard и защита сцен. LSFG 4 требует отдельного совместимого ядра.
- Добавлены тесты дедлайнов фаз, порядка, миграции FPS и безопасного масштаба. Проверка реальных FPS, задержки, качества и нагрева на разных Snapdragon/Adreno обязательна.

## 0.9.112 — исправление очереди LSFG
- Оригиналы поступают в очередь независимо от Vulkan; готовые фазы вставляются по PTS, выдаётся один кадр за VSYNC, а не последний просроченный. Увеличен запас времени для вычислений (около 100 мс при 30→60); догоняющий сброс ограничивает накопление задержки.
- Пропущенный входной кадр не интерполируется через другой известный оригинал. Сохранены AHB fence, защита разрыва сцены, тепловой guard, SGSR1 и выбранный FPS. Очереди ограничены, фазы не вытесняют оригиналы.
- Удалены неиспользуемые RGB identity шейдеры/класс/тесты, сохранены проверки захвата и качества. Добавлена проверка 30→60 с задержанными фазами и жёстким ограничением очереди, новые счётчики готовых фаз и глубины очереди. Нужна проверка на устройстве.

## 0.9.111 — буферизованный LSFG
- Ограниченные независимые GLES-очереди входных и готовых кадров (3 и 6 слотов), копирование результата из Vulkan AHB до следующей заявки, выдача по монотонным PTS и фазам. Следующая пара запускается по завершению worker, независимо от вывода; новый fence защищает все предыдущие GLES-чтения AHB.
- Планирование VSYNC без сна GL-потока; одна дополнительная выходная длительность буферизации, ограничение задержки при голодании. Масштаб LSFG фиксируется при запуске сессии; изменения настройки применяются при следующем запуске. Реальные разрывы захвата не компенсируются длинной экстраполяцией.
- Useful/FG/output FPS по подтверждённым EGL present при наличии данных, отдельно обозначен fallback по submission. Интервал глубоких atlas-снимков при FG не меньше 1 секунды. Нативный алгоритм, SGSR1 и защитные fence сохранены.
- Проверка плавности, нагрузки и качества на Adreno/Turnip обязательна.

## 0.9.110 — непрерывный LSFG
- Генерация фаз по выбранной выходной частоте независимо от идентичности кадров: удалена полноразмерная RGB-проверка и пропуск истории на неподвижных сценах. Сохранена защита разрыва сцены.
- Фаза должна следовать именно за оригиналом A; контроль полной задержки пары, повторных промахов и стабилизация кредита около целых коэффициентов. Отключены native-rate и искусственный backoff; при исходной частоте не ниже цели дополнительные фазы не требуются. Сохранены тепловой и аварийный guards.
- Реальная плавность и артефакты требуют аппаратного теста. Число фаз ограничено тремя на пару, а выход — дисплеем и лимитером.

## 0.9.109 — сокращение задержек проверки пары LSFG
- Лог 0.9.108: при движении стабильные окна 60 useful FPS чередуются с провалами до 32–48; проверка пары до 66 мс, Vulkan wall-time до 27 мс, отдельные пропуски источника. Статичные одинаковые кадры не считаются синтетическим движением.
- Точная RGB-проверка выполняется по блокам 2x2 через texelFetch (включая нечётные края) в отдельном R8 FBO, не затрагивающем hold. Уведомление GL после завершения fence идёт напрямую с worker, без UI-таймера. Уже готовая движущаяся пара может быть отправлена до вывода сохранённого B; подготовка после вывода синтетического кадра предшествует диагностике. Scene cut, точность, шейдеры LSFG/SGSR1 и синхронизация AHB сохранены.
- При просрочке проверки и появлении более нового источника выводится свежий оригинал, а старый результат обновляет только историю; монотонность ID не нарушается. CI проверяет нечётные размеры, точное RGB-сравнение и дедлайн; аппаратная проверка обязательна.

## 0.9.108 — восстановление вывода LSFG
- Лог 0.9.107: 2109 исходных, 1948 повторных и 0 синтетических фактических present. Убрано автоматическое отбрасывание готовой актуальной фазы исключительно по одному выходному интервалу. Сохранены проверки хронологии, смены сцены, устаревания и владения буферами.
- При кратковременной перегрузке контекст не уничтожается; точность автоматически понижается ступенями до 25% (выбранное значение — верхняя граница), короткий backoff только после повторных пропусков на минимуме. Обычное опоздание не запускает повторный прогрев истории; уже показанный оригинал обновляет только историю. Следующая пара подготавливается после последней синтетической фазы без нарушения порядка оригиналов; нет постоянного урезания числа фаз при минимальной точности. Пропущен полноразмерный identity-pass для пар без генерационного кредита.
- В HUD выход и время кадра учитывают оригиналы + сгенерированные кадры, без повторов; лог отдельно содержит физический output, useful_fps, фазы, причины отбрасывания/байпаса, масштаб, ожидание EGL fence и wall-time Vulkan (не GPU timestamp). SGSR1 и захват сохранены. Проверка на Adreno/Turnip с реальной DLL обязательна.

## 0.9.107 — возврат LSFG (Vulkan)
- Удалён самописный GLES-генератор. Импорт пользовательского Lossless.dll, асинхронная валидация, DXBC→SPIR-V и кэш Vulkan с привязкой к GPU/драйверу.
- В игре загружаются кэшированные шейдеры, используется один переиспользуемый командный буфер с fence. GLSurfaceView не ждёт завершения Vulkan на CPU. Пропущенный результат не переиспользует ещё занятый AHB. Выход генератора — непосредственно в неизменённый SGSR1; копии входа и удерживаемого кадра только на GPU.
- Цель 45–120 FPS одним ползунком, точность 25/50/75/100%, независимый лимитер. Адаптивное количество фаз, отключение потока при статике, смене сцены, избыточной нагрузке и сильном нагреве, выход оригиналов при сбое. Реальные FPS, HUD, артефакты и температура требуют проверки на устройстве.
- GPLv3 для проекта; лицензии зависимостей сохранены.

## 0.9.106
- Gradient/Census: адаптивный порог в тёмных зонах, нулевая уверенность без локальной текстуры; подавление одиночных выбросов 3×3 в пикселях захвата.
- SYNTH: непрерывный вес проекции, свежий оригинал при локальной недостоверности без переключения фазы; сохранены отдельные правила смены сцены и дедлайна.
- Автобайпас при цели 60 FPS: вход от 54 FPS, возврат ниже 50 FPS после трёх подтверждений; предрасчёт и проверка идентичности отключаются в байпасе. SGSR 1 и захват не изменены.
- Добавлены тесты тёмных областей, выбросов, фазы отката и гистерезиса. Проверка на Adreno/Turnip требуется.

## 0.9.105
- Gradient/Census SYNTH: прямые линейно фильтрованные поля, проверка взаимной геометрии и уверенности, без старого яркостного подавления и повторных обратных проекций. При недостоверном движении, смене сцены или нехватке бюджета — ближайший исходный кадр; при односторонней видимости — достоверная проекция. Возможен повтор вместо интерполяции. Исправлена проверка эффективного масштаба в отложенном предрасчёте ThermalGuard; срочный Motion ограничен при тепловой нагрузке. SGSR 1, UI, захват и временная политика сохранены. Проверка на Adreno/Turnip обязательна.

## 0.9.104
- SYNTH: взаимно обратные векторы не передают доказательство движения чужой поверхности без проверки принадлежности траектории; независимое подтверждение каждой стороны сохраняется. Добавлена GLES-проверка фактической функции передачи доказательства в обоих направлениях. RGBA8, механизм захвата и временная политика 25–45 → 60 не изменены. В двух логах 0.9.103 все 121 выборочные проверки копирования совпали; 62 подозрительных события синтеза не доказывают причину всех визуальных дефектов. Проверка на Adreno/Turnip обязательна.

- В боковой шторке «Разрешение захвата»: 540 / 600 / 720. 540p применяется при следующем запуске игровой сессии, сохраняет пропорции и поворот; 720p остаётся по умолчанию. Ползунок качества 1–5: усилены ступени 3–5 (0.70 / 1.00 / 1.35 вместо 0.60 / 0.80 / 1.00); ступени 1–2, ограничение ореолов, количество выборок и проходов сохранены. Добавлены тесты геометрии и фактического GLES-усиления.

## 0.9.103
- SYNTH: общая фотометрическая модель теперь требует совпадения обоих концов траектории, а не только противоположности векторов. Более строгий вариант обратной проекции отвергнут: регрессия панорамирования в CI 257 (MAE 4.192 при лимите <3). Восстановлены проверенная геометрия и существующая модель подтверждения движения; тест панорамирования не ослаблен. Добавлена GLES-проверка принадлежности траектории. Захват, RGBA8, качество и временная политика 25–45 → 60 сохранены. Проверка на Adreno/Turnip обязательна.

## 0.9.102
- SYNTH: обратное отображение вычисляется по фактической исходной координате и её собственному полю движения. Исправлен последний непроверенный сдвиг при неоднородном поле; ограниченное уточнение и проверка остаточной ошибки проекции. Тест аналитического обратного отображения при растяжении/сжатии; сохранены общие fragment/compute формулы, RGBA8 и качество.
- Предрасчёт Motion: команды следующей пары выполняются после текущего EGL swap в том же GL-контексте; повторная неблокирующая проверка fence непосредственно перед запуском. Срочные и подготовленные пары используют одинаковый набор кандидатов; добавлены покадровые статусы fence с ID исходной операции и временем наблюдения (не точное время завершения GPU). Динамические 25–45 → 60 FPS и задержка 48 мс не изменены. Лог 0.9.101: 100 совпадающих проверок копирования, 87 подозрительных визуальных событий, 39 событий нарушения ритма подачи; подозрения не равны подтверждённым артефактам. Необходима проверка на Adreno/Turnip без/с глубокой диагностикой.

## 0.9.101
- SYNTH: достоверность движения оценивается по одной и той же исходной координате; перепад освещения в точке вывода больше не подтверждает чужой вектор. Добавлен тест неподвижной полосы света/тени с ложными взаимно обратными векторами в fragment и compute. Сохраняются RGBA8, барьеры, захват, качество и динамические 25–45 → 60 FPS. Требуется проверка мерцания и нагрева на Adreno/Turnip.

## 0.9.100
- Глубокий лог содержит lossless zlib+base64 данные: 32×24 исходные карты проб, RGB полосы целостности и выборочные атласы до 96 px по длинной стороне (A/B, selected, окно до EGL swap, прямое/обратное поле движения). Привязка к ID, PTS, фазе и доступным стадиям. Обычный/расширенный режимы не записывают изображения. Асинхронные FBO/PBO без ожидания, ограниченная очередь компрессии, счётчики пропусков и адаптивный бюджет. Лог может содержать игровой контент и быть большим; это не полная видеозапись и не гарантия обнаружения каждого дефекта. Motion, качество и целевой FPS сохранены.

## 0.9.99
- Автоматический тест при включении диагностики: в расширенном режиме отмечает нарушения PTS и ритма кадров, в глубоком — также подозрительные перепады яркости, тени, цветовые отклонения, полосы и ошибки копирования. Асинхронная проба 32×24 с целевым интервалом 120 мс и адаптивным снижением частоты при нагрузке; дополнительная проверка тайлов не чаще 750 мс. Лог сохраняет время, ID и пару кадров, показатели и координаты. Кнопка ручной отметки больше не нужна. Пороговые детекторы не доказывают повреждение; измерить полноту обнаружения и накладные расходы на устройстве. Алгоритмы FG и качества сохранены.

## 0.9.98
- Три уровня диагностического лога с выбором при включении. Расширенный: покадровые ID захвата/вывода, пары, фаза, GPU-таймеры, фактические EGL-метки. Глубокий: непрерывная выборочная трассировка RGBA, контроль целостности и числовые карты тайлов; отметка артефакта в игровой панели. Без сохранения скриншотов. Алгоритмы Motion, синхронизация, AIQuality и 25–45 → 60 FPS не изменены. Требуется измерение влияния диагностики на устройстве.

## 0.9.97
- Кандидат на устранение мерцания: ограниченная компенсация gain/bias при оценке Motion и SYNTH, без коррекции итогового RGB. Срочный Motion использует облегчённый MID при бюджете от половины слота; режим пары сохраняется в кеше до вытеснения. Добавлены тесты и счётчики срочного Motion. Проверка на Adreno/Turnip обязательна.

## 0.9.96
- Ограничены экстренные расчёты Motion по готовности GPU и сроку вывода; при пропуске используется интерполяция текущей пары в её реальной фазе. Подготовка только полезных пар, сохранение оценки частоты при прямом разрыве PTS, устранение искусственного удержания старейшего кадра при восстановлении. Уточнены счётчики повторов, задержек импорта и фактического вывода EGL без тяжёлой трассировки. Ограничена достоверность поля движения геометрическим покрытием соседних тайлов. RGBA8, AIQuality, глубина буфера, барьеры и подпись сохранены. Проверка теней, температуры и задержки на устройстве обязательна.

## 0.9.95
- Выбор кадров по времени вывода вместо широкого округления оригиналов для дробных FPS; сохранён буфер 48 мс. Подготовка известной пары в свободном слоте оригинала. Снижение влияния слабых векторов на соседние области и единая оценка освещения при выборе движения; сохранены RGBA8, compute-вывод, синхронизация, AIQuality. Проверка реальной плавности, мерцания и нагрева на устройстве обязательна.

## 0.9.94
- Исправлено сравнение неподвижной и смещённой гипотез при изменении освещения; сохранена яркостная подсказка поля движения в режиме без истории. При достоверно отвергнутом движении сокращено число выборок RGB и поля без изменения временной фазы. RGBA8, compute-вывод, синхронизация, AIQuality, захват и целевые 60 FPS сохранены. Мерцание, плавность и нагрев требуют проверки на устройстве.

## 0.9.93
- Сокращён целевой буфер Motion с 66,7 до 48 мс. Стабильная детализация и единая обработка пары, история предыдущей пары не используется. Предварительный расчёт только ближайшего слота, подавление слабого конфликтующего движения на стабильных участках, GPU-проба только при включённой трассировке. Сохранены 25–45 → 60 FPS, AIQuality, захват и интерфейс. Проверка мерцания, нагрева и задержки на устройстве обязательна.

## 0.9.92
- Генерация 25–45 → 60 FPS по меткам захвата, буфер 66,7 мс и подготовка движения заранее. Добавлены история векторов, адаптивный поиск на границах и диагностика по всей текстуре. AIQuality и GPU-импорт сохранены. Плавность, нагрев и артефакты на Adreno 830 с Turnip и системным драйвером требуют проверки на устройстве.
- В 30-секундной трассировке GPU поля tiles_copy_a/b и tiles_synth показывают максимальное потемнение, перепад между соседями, ошибку копии или превышение яркости и инвертированную яркость. После @ указан индекс участка с наибольшим потемнением в сетке 64×8 снизу вверх. Реальное движение тоже может вызвать эти перепады.
- Для tiles_motion, tiles_mid и tiles_refine записываются расхождение соседних векторов, ошибка прогноза, недостоверность и длина движения в единицах упакованного поля. Временная ошибка измеряется только для REFINE при доступной предыдущей паре. Статистика presented_* использует метки EGL, если драйвер их предоставляет.

## 0.9.91
- Estimate local motion using exposure-compensated patch residuals in coarse, intermediate and RGB refinement searches, instead of treating illumination differences as displacement. Retain the same spatial taps, GPU-only capture, compute synthesis, adaptive 25–45 FPS playout and quality. Add a shader regression checking measured geometry under changing illumination. Hardware validation remains required.

## 0.9.90
- Preserve the measured capture clock when correcting playout targets. Keep pending capture/retirement work scheduled even when a GPU fence is busy or the display ring is idle. No changes to Motion math, GPU-only capture ownership, compute barriers, or quality. Add regression tests for forward rebases and pending capture work. Hardware validation remains required.

## 0.9.89
- Interpolate both matched endpoint colors along each accepted motion trajectory at the requested time before visibility arbitration. One-sided flow no longer changes exposure time. Preserve compute synthesis, immutable RGBA8, single-context GPU import, existing cadence and quality. Reuse existing RGB samples; add asymmetric-confidence exposure regression in fragment and compute. Device validation remains required.

## 0.9.88
- Keep the 0.9.87 compute/imageStore output and GPU-only capture. Remove the confidence-dependent early fallback phase from Motion; unwarped RGB always uses the requested display time, including shadows and opposing exposure changes. Accepted optical flow and GPU barriers remain unchanged. Add forward/reverse exposure tests in fragment and compute. Restore nearby original endpoints when both adjacent source pairs are locally close to 2:1; fractional samples retain exact target time and irregular pairs retain existing limits. Hardware validation remains required.

## 0.9.87
- On GLES 3.1+, run the same Motion synthesis math in a compute shader with immutable RGBA8 output and explicit GPU memory visibility barriers, bypassing the full-resolution synthesis FBO draw. Preserve the existing capture modes, optical flow, cadence and presentation quality. This is a candidate for the common render-path corruption, not a confirmed hardware fix.
- Read the actual output viewport centre in optional integrity traces even when its dimensions differ from capture. Add Mesa regression cases for compute/fragment agreement, repeated output writes and complete coverage at 600p and 720p. Turnip device validation remains required.

## 0.9.85
- Migrate existing capture selections once to the existing HardwareBuffer GPU import path on eligible devices; compatible and PBO choices remain selectable. On API 33+ with native ES3 support, request GPU-only RGBA HardwareBuffers explicitly and do not map them on CPU; prefer external EGLImage sampling with GPU-only blit fallback; producer images are retained through the GPU copy fence. If import fails, restart using the separate compatible capture mode.
- Copy full-size RGBA frames into the interpolation ring at exact texel coordinates on ES3; explicitly reset PBO unpack state. Align the long edge of the capture and output to 16 pixels while keeping the selected 600/720 short edge; preserve motion formulas, adaptive cadence and quality.
- Report A/B copy deltas separately and clarify the presealed reuse counter. Device validation with Turnip is required.

## 0.9.72
- Reduce false motion on repetitive horizontal pans and prevent rejected vectors from producing block edges during exposure changes. Keep adaptive playout and the existing pass count.
- TXT diagnostics separate source gaps, slow frames and CPU submission times. With logging, sample motion confidence and rejection causes on up to two generated frames per second when time permits. No images are saved.
- Exercise both pan directions from 16 to 40 pixels, exposure changes and rejected vectors at several phases on software GLES.

## 0.9.71
- Use adaptive timing throughout 25–45 FPS, including fractional input and 30 FPS. Remove the half-slot delay change and midpoint lock from playback.
- Reuse nearby originals, ease unreliable motion through the midpoint and refine low-contrast motion in shadows. No extra rendering passes.
- Test fluctuating source timing, endpoint selection, midpoint continuity and dim moving textures.

## 0.9.70
- Restore the side handle during gameplay. Tap or swipe it to open the panel. Back closes the panel and has no effect when it is already closed during play.
- Retain the 0.9.69 adaptive frame generation and capture paths.

## 0.9.69
- Restore the existing GLES 3 Motion path for 25–59 FPS input targeting 60 FPS. Use fixed midpoints at 30 FPS, interpolate at display time for other rates and bypass synthesis at native 60 FPS. Correct the initial motion search on repeating patterns without adding samples. Keep Blend on GLES 2 and preserve the thermal bypass.
- Use the same raw and normalized timestamps for motion preparation and presentation. Recover after six stable intervals instead of nine. Skip redundant source-grid and release checks.
- Exercise the runtime selector from 25 through 60 FPS in 0.1 FPS increments, across rate changes and during a continuous 25–45–25 FPS sweep. Capture settings and image enhancement are unchanged. Verify heat and intermittent stripes on Adreno with both compatible and asynchronous RGBA capture.

## 0.9.68
- Clear the frame interval history on capture discontinuities and estimate the source rate over 12 intervals. Keep the existing clock anchor across forward gaps.
- Allow an extra 8.3 ms of playout delay for stable 30 to 60 FPS generation. Native 60 FPS retains the previous delay.
- Increase detail strength within the existing single pass and retain local edge limits. Capture and Blend are unchanged. Intermittent stripes and thermal behavior still need verification on Adreno.

## 0.9.67
- Keep main Settings limited to panel side/position, diagnostic log and updates; graphics, shader and statistics controls remain in the side panel. Preserve conditional error reporting. Statistics HUD uses a 40% opaque black background.
- Passive TXT diagnostics: remove live GPU timers, EGL present polling, diagnostic draw fences and repeated frame-hold events; buffer disk writes and only query CPU/GPU sensors requested by the HUD. Preserve ownership fences and frame counters.
- Use explicit RGBA8 upload storage on ES3, highp Blend samplers and explicit final-output GL state. Add odd-width RGB blend regression. These hardening changes require on-device validation; the source of intermittent stripes is not yet proven.

## 0.9.66
- Unified flat black/graphite Steam Deck-inspired main app, side panel, selectors, switches, sliders, shader list and update button. Keep compact handle-anchored panel geometry; remove the panel Back button (outside tap and system Back still close it).
- Share image, shader and performance settings between the main app and overlay. Rename FPS statistics to Statistics; independently select 13 metrics, hide configuration rows when disabled.
- Transparent color-coded HUD with separate startup/error messages. Show input/output/generated FPS, estimated frame interval, capture size, quality, CPU/GPU data, RAM and battery where available; unsupported sensor readings show a dash.
- No changes to the graphics pipeline; real-device layout, touch-through and sensor validation required.

## 0.9.65
- Use a rotation-independent compact panel height: half the long display edge, capped by the short edge and available safe insets. Landscape no longer halves its already short height. Preserve width, handle anchor, scrolling and all graphics settings.

## 0.9.64
- Compact side panel: retain the existing width and use half the display height, anchored to the configured handle center and side, clamped within safe vertical display insets. Keep settings and side tabs scrollable in short landscape layouts.
- No changes to capture resolution, frame generation or GPU pipeline. Verify panel placement, cutouts, rotation and scrolling on device.

## 0.9.63
- Replace the image tab heading with a 600/720 capture resolution selector above Quality, using existing segmented controls. Default 720; reset or unsupported legacy values fall back to 720.
- Snapshot the selected short edge at capture launch. Match source and GLES output to the original display aspect ratio; retain dimensions and DPI for the session, except for orientation axis swaps. Changing the setting only affects the next capture.
- 2510×1156 gives 1303×600 or 1563×720. No additional GPU passes, crop probes or live resolution checks. Existing generation, quality and fullscreen presentation unchanged.
- Add 600p, legacy preference, default and rotation geometry regression cases; real-device performance and UI validation remain required.

## 0.9.62
- Calculate the capture and GLES output dimensions once from the original screen aspect ratio with a 720-pixel short edge (2510×1156 → 1563×720; 1920×1080 → 1280×720). Preserve the existing 2560-pixel long-edge safety limit for extreme ratios.
- Keep session dimensions and scaled DPI unchanged on layout/inset changes; only a genuine OS orientation change swaps axes. Surface replacement reuses the same session geometry.
- Fullscreen presentation uses the existing Android compositor; no extra GPU upscaling pass, live crop probe or aspect-ratio recalculation. Existing stretch/fit setting, RGBA Async, Blend, quality and 60 FPS target retained.
- Add geometry regressions for wide, portrait, square and rotated screens. Physical-device validation remains required.

## 0.9.61
- Use producer geometry and the existing viewport for stretch, rather than inferring crop from dark game pixels. Embedded black padding is retained when the producer itself includes it.
- Stop periodic content/capture/output pixel readbacks in the live renderer; retain timing, cadence, capture and presentation diagnostics. No new GPU passes, waits, buffers or artifact masking.
- Preserve the established producer clock offset across forward capture gaps; reset on a new timestamp epoch. Add clock-recovery regression checks.
- Physical-device verification of periodic artifacts, source stalls and 30-to-60 smoothness remains required.

## 0.9.60
- Blend: disable exact-frame identity GPU queries and their full-size scratch allocation. The motion path retains its existing behavior.
- Preserve RGBA Async, fixed 720p, existing crop, quality/color settings and the 60 FPS target. No new rendering passes, synchronization waits or artifact masking.
- Add roadmap and release history. Device verification of stripe/block artifacts is still required.

## 0.9.59 / build-153 — 2026-12-20
- Reject incoherent content crop measurements and confirm only fresh frames; isolate identity queries from live synthesis and hold textures. Fixed 720p, quality and 60 FPS target retained.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-153)

## 0.9.58 / build-151 — 2026-12-20
- Fixed midpoint blend; compatible single-context RGBA default with optional capture backends; reduced unused GPU resources, staging fences and bounded cadence jitter. Fixed 720p, quality and 60 FPS target retained.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-151)

## 0.9.57 / build-150 — 2026-12-20
- Default single-context RGBA capture; optional shared CPU upload and hardware import; alternate midpoint blend and sparse texture integrity diagnostics. Fixed 720p, quality and 60 FPS target retained.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-150)

## 0.9.56 / build-149 — 2026-12-20
- Isolated RGBA8 frame-generation textures, GPU-only ring copy, texture feedback guards, safer motion fallback and preparation fencing. Fixed 720p capture and quality levels unchanged.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-149)

## 0.9.55 / build-147 — 2026-12-20
- Fixed 720p capture and presentation, single-pass adaptive detail levels 1–5, coherent render settings, simplified preparation deadline, preserved hardware-buffer synchronization.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-147)

## 0.9.54 / build-146 — 2026-12-20
- 720p capture, bounded SGSR1 with stronger integrated adaptive sharpening, conservative 30-to-60 midpoint generation, motion-only preparation and thermal protection.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-146)

## 0.9.53 / build-144 — 2026-12-20
- Fixed 720p capture, single-pass SGSR1 upscaling and sharpening with FSR fallback, bounded 900p processing, thermal reduction and improved prepared-frame reuse.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-144)

## 0.9.52 / build-141 — 2026-12-20
- Selectable 540/600/720p capture, 900p reconstruction and sharpening, native output, safer motion fallback and deadline-aware preparation.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-141)

## 0.9.51 / build-138 — 2026-12-20
- Single-copy hardware capture, native output, 60 FPS cadence, adaptive identity and GPU-aware preparation, unchanged EASU/RCAS quality.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-138)

## 0.9.50 / build-135 — 2026-12-20
- Adaptive frame fallback, bounded FSR EASU reconstruction, native output, safe static-frame reuse, and separate SR/FG diagnostics.
- [Release](https://github.com/josywtf-gif/AIScaler/releases/tag/build-135)

Earlier historical notes remain in [README.md](README.md).
