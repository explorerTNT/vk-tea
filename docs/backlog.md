# Бэклог портирования: что брать из VK Coffee

> Статус на 2026-11-27 (после v0.9.0): лента, профиль, чат (контекстное меню, цитаты, fwd-блоки, LongPoll + голосовые), авторизация, аудио (плейлисты, оффлайн-HLS, таймер сна), друзья, сообщества, фото, видео, закладки, поиск, ответы, документы, тёмная тема и само-обновление - готовы.
> Детальный текущий статус см. в README (раздел Roadmap). Ниже - полная карта референса.

Полный список модулей оригинала (`su.operator555.vkcoffee`), с приоритетами и ссылками на референс-код.
Пути указаны от `vk-tea-reference/jadx-code/sources/su/operator555/vkcoffee/` (Java) и `vk-tea-reference/apktool-res/res/` (ресурсы).

Приоритеты: **P0** - ядро без которого приложение не приложение; **P1** - то за что любили Coffee; **P2** - приятные бонусы; **DROP** - не портируем.

## 1. Хост и навигация

- [x] P0 **Тулбар-дропдаун** «Новости ▼» - переключение разделов из заголовка + бейдж уведомлений на бургере - `ui/navigation/ToolbarHelper`, `navigation/Navigator` — готово: дропдаун сортировки и списков ленты, дропдауны разделов (друзья/группы/ответы/аудио), бейдж непрочитанных на бургере
- [x] P0 **Быстрый поиск** по кнопке лупы - `fragments/search/QuickSearchActivity`, `fragments/search/ExtendedSearchFragment` — готово: подсказки (`search.getHints`), люди (`users.search`), сообщества (`groups.search`); расширенный поиск по параметрам (пол/возраст/город) остаётся
- [x] P1 **Мини-плеер в меню** (закреплён над пунктами) - layout `menu_audio_player.xml`, логика в `ui/widget/MenuListView` (~строка 900: play/pause, прогресс, обложка) — готово: `AudioMiniPlayerView` в боковом меню (у Coffee закреплён над пунктами, у нас под списком - суть та же)
- [x] P1 **Пользовательская сортировка меню** - `MenuListData` сохраняет позиции пунктов под стабильными именами и поддерживает сброс. В VK Tea собственная реализация: в настройках можно перетаскивать пункты или перемещать их стрелками, сохранять и сбрасывать порядок. Порядок хранится локально; реальная проверка TalkBack остаётся.
- [ ] P1 **Друзья/группы в меню** - раскрытые секции с онлайн-статусами - `MenuListView$UserViewHolder`, `left_menu_item2.xml`
- [x] P1 **Дни рождения в меню** - `left_menu_item_birthdays.xml`, `BirthdayViewHolder`: сегодня, иначе завтра, с переходом в профиль; данные загружаются при открытии меню и изолируются по сессии. Ограничения и референс — [menu-birthdays.md](menu-birthdays.md).
- [ ] P2 **Иконки приложения на выбор** - activity-aliases `.VKCoffee*` в манифесте
- [ ] P2 **Полноэкранный свайп открытия меню** (fullSwipe) - `slidingmenu/` + `CoffeeSimpleGestureFilter` + настройки скорости свайпа

## 2. Авторизация и аккаунты

- [ ] P0 **VK ID вход** - современная замена `AuthActivity`, `WelcomeActivity`, `CaptchaActivity`, `ValidationActivity`, `activities/SignupActivity`, `activities/RestoreActivity` (свой код, VK ID SDK; работает без GMS) — упирается в политику VK: VK ID-токены получают доступ только к имени/фото (error 1051 на методы API), полноценный вход остался прямым (логин/пароль); VK ID-код живёт в `AuthWebViewActivity` на случай изменений
- [ ] P1 **Мультиаккаунт** - иконка «люди» в хедере меню - `ic_menu_multi`, `auth/VKAccountManager`
- [x] P1 **Хедер меню с данными аккаунта** - аватар, имя, статус, размытая шапка - `left_menu_item_me.xml`, `updateUserInfo()` в MenuListView — готово: аватар/имя/статус + обложка, тап открывает свой профиль
- [ ] P1 **Пин-код блокировка приложения** - `PinCodeViewCoffee`, пункт меню «Заблокировать» (`ic_menu_lock`)
- [ ] DROP `SDKAuthActivity`, `sdk/*` (VK SDK для сторонних приложений мёртв)

## 3. Аудио - приоритет №1

- [x] P0 **Ядро плеера** на Media3: свой `AudioPlaybackService` (`MediaSessionService` + ExoPlayer), очередь, состояние, repeat/shuffle, контроллер. «Мои аудиозаписи» загружает библиотеку текущего аккаунта через `audio.get` с пагинацией; `audio.getById` получает актуальный URL при подготовке трека. VK-очередь и позиция восстанавливаются на паузе. Контракт и ограничения — [audio-playback.md](audio-playback.md).
- [x] P0 **DataSource-слой**: `player/exo/AudioOkHttpDataSource` (сеть), `AudioFileDataSource` (локальный кеш), `AudioCacheHelper` - переносится на Media3 почти 1:1 — готово своим вариантом: `VkAudioMediaSourceFactory` + `AudioSources` (сеть) и `AudioOfflineCache` (локальный кеш), архитектура Coffee не копировалась
- [ ] P0 **Локальный прокси** (обход истекающих URL + кеш) - `player/proxy/PlayerProxy`, `ClientThread`, `LockFile`, `QueryData`
- [x] P0 **Фоновое воспроизведение + MediaSession** - foreground-сервис, системное управление, audio focus и пауза при отключении проводной гарнитуры через Media3. Эмуляторная проверка описана в [audio-playback.md](audio-playback.md); физическая гарнитура и локскрин телефона требуют отдельной проверки.
- [x] P1 **Полноэкранный плеер** — `AudioPlayerActivity` + layouts (`audio_player_*`): обложка-заглушка, перемотка, основные кнопки и меню по скриншотам Coffee; общий мини-плеер закреплён снизу основного экрана. Текст текущей VK-аудиозаписи запрашивается по нажатию при наличии `lyrics_id`, similar/artist остаются недоступны; см. [audio-playback.md](audio-playback.md).
- [x] P1 **Скачивание треков / оффлайн** — прямые файлы и поддерживаемые HLS VOD сохраняются в ограниченный приватный кеш (`AudioOfflineCache` + `HlsOfflineDownloader`); live, DRM и отдельные audio renditions не поддерживаются.
- [x] P1 **Плейлисты** — просмотр, создание, изменение состава, переименование и удаление собственных плейлистов; контракт сверён с APK VK 8.201, живое изменение аккаунта не проверено.
- [x] P2 **Голосовые сообщения (плеер)** - `VoiceMessagePlayer`: прямая CDN-ссылка из истории играет сразу, `docs.getById` (алфавитная сигнатура) - фолбэк; проверено на реальном аккаунте
- [x] P2 **HLS-потоки** - Media3 встроенный HLS + офлайн-снапшоты
- [ ] DROP `player/ads/*` (instream-реклама VK мертва)

## 4. Сообщения

- [x] P0 **Список диалогов** - «Избранное» для диалога с собой (иконка закладки), диск-кеш имён/аватарок (`PeerCache`), счётчики непрочитанных. Референс - `fragments/messages/DialogsFragment`
- [x] P0 **LongPoll realtime** - `MessageLongPoll`: новые сообщения в открытых экранах и счётчиках (реалтайм проверен на реальном аккаунте); фоновые push-уведомления не реализованы
- [x] P1 **Переписка** (чат, вложения, голосовые) - пузыри Coffee 9-patch, фото/видео/wall-вложения (открываются нативно), тёмная тема
- [x] P1 **Пересылка сообщений** - `MessageForwarder`
- [x] P1 **Работа с сообщениями** (багрепорт «невозможно работать с текстом») — контекстное меню (ответ/копировать/редактировать/удалить/обращение), мультивыделение, ссылки; `reply_to` требует API 5.92 (проверено живым запросом), быстрая пересылка в текущий чат через бар поля ввода (WriteBar Coffee)
- [x] P1 **Цитаты и пересланные** (багрепорт «ужасное отражение») — вложенные блоки `message_fwd_include`, цитата-полоска с перемоткой к оригиналу, статусы иконками; ответ официального клиента на чтении в 5.82 - урезанный `fwd` без `id`, детект по этому признаку
- [x] P1 **Закреплённые сообщения** - планка под шапкой чата (`messages.getConversationsById`: `getConversations` игнорирует `peer_ids`), тап подгружает историю от закрепа (`start_message_id`) и матает к нему
- [x] P0 **Постинг на стену** (записи + фото) - `NewPostActivity` + `WallPostPublisher`; экран и кнопки профиля по макетам Coffee (`update_status.xml`, `profile_post_buttons.xml`)
- [ ] P1 **Отключение «прочитано»/«набирает»** - частично: общая настройка и индивидуальный выбор для каждого диалога управляют отправкой `messages.markAsRead`; набор текста VK Tea сейчас не отправляет. Проверка поведения с реальным VK остаётся; ограничения описаны в [chat-privacy.md](chat-privacy.md).
- [x] P2 **Голосовые сообщения (запись)** - `VoiceMessageRecorder` + волна `VoiceWaveform`; отправка проверена на реальном аккаунте

## 5. Лента, профиль, контент

- [x] P0 **Лента новостей** — `fragments/NewsFragment` (лента + фильтры `NewsfeedFilterListFragment`), сегмент «Истории | Запись»
- [x] P1 **Профиль** — `fragments/ProfileFragment` (+ `fragments/discussions/ProfileUtils`): обложка, кнопки, счётчики, стена с нативным открытием постов
- [x] P1 **Друзья: основной раздел** — «Все» / «Онлайн», поиск по полному списку, сортировка по имени, аватарки / статусы, обновление свайпом, переходы в профиль и диалог; состояние удерживает `FriendsViewModel`. Референс — `fragments/friends/FriendsFragment`, `FriendsListFragment`, `data/Friends`. Заявки, папки, дни рождения и дисковый кеш остаются отдельными задачами.
- [x] P1 **Сообщества: основной список** — вкладки «Все» / «Управление», поиск по названию / короткому адресу, аватарки, тип и число участников, обновление свайпом; `GroupsViewModel` удерживает полный снимок при повороте, строка открывает нативную страницу сообщества со стеной. Референс — `fragments/groups/GroupsFragment`, `AllGroupsFragment`, `data/Groups`, `api/groups/GroupsGet`. Приглашения, отдельный календарь мероприятий, вступление / выход, создание и дисковый кеш остаются отдельными задачами.
- [x] P1 **Фото** — `fragments/photos/*`, `ImagePickerActivity`, `PostPhotoActivity` — готово: раздел «Все фото»/«Альбомы» (`photos.getAll`, `photos.getAlbums`, `photos.get`) и просмотрщик; создание альбомов, отметки и загрузка в альбом остаются
- [x] P1 **Видео** — `activities/VideoPlayerActivity`, `YouTubeVideoPlayerActivity`, `VideoEmbedPlayerActivity`, `fragments/videos/VideosFragment` — готово: список своих видео + поиск (`video.get`, `video.search`), Media3-плеер; альбомы видео и загрузка остаются
- [x] P1 **Ответы/уведомления: основной список** — `notifications.get`, обновление, страницы и переходы к распознанным объектам; права токена и полнота истории зависят от VK. Фильтры, фоновая доставка и сброс счётчика остаются отдельными задачами. Референс — `fragments/feedback/NotificationsFragment`, `api/notifications/NotificationsGet`.
- [x] P1 **Закладки** — `fragments/fave/FaveFragment` — готово на современном едином `fave.get` (старые `fave.getUsers/getPosts/...` мертвы); удаление закладок остаётся
- [x] P2 **Документы** — `fragments/documents/DocumentsViewFragment` — готово: список/поиск/постраничная загрузка (`docs.get`), [контракт](documents-reference.md)
- [ ] P2 **Игры** — `fragments/GamesFragment`, `GameCardActivity` (часть роутов мертва → WebView)
- [x] P2 **Репост** — `RepostActivity` — готово через панель «Поделиться» (`PostSharing`/`ShareActivity`: `wall.repost` на свою стену / отправка в диалог), не отдельным экраном
- [ ] P2 **Загрузка фото/видео** — `upload/*` [27 классов], `UploaderIntentService`, `VideoUploadDialog` — частично: фото на стену готово (`WallPostPublisher`); загрузка видео и фото в альбомы остаются

## 6. Фирменные фичи Coffee

- [x] P1 **Тёмная тема** - `caffeine/ui/Theme` (DARK_MODE + `Theme.Key.*` колорация всех view) - `BaseStyleDark`, пункт меню «Темная тема» `ic_menu_darktheme` — готово на values-night с переключением на лету (не через Theme.Key-движок Coffee)
- [ ] P1 **Темы оформления** (тема-движок Coffee, сторонние темы) - `caffeine/ui/Theme` + загрузка тем через `CaffeineDownloader`
- [ ] P1 **Невидимка/offline** - `ic_menu_offline`, `OnlineData`
- [ ] P1 **Слежка** (события друзей: выход в сеть, прочтение) - `caffeine/spyevents/`, `EventsGeneralFragment`, пункт меню `ic_menu_spy`
- [ ] P2 **Обход блокировок аудио** - `caffeine/ProxyUtils`, `NetworkCaffeineProxy`, `vpn/ToyVpnService`, список прокси из OTA-конфига - **осторожно**: легально серо, делать опционально
- [ ] P2 **Жесты** - `CoffeeSimpleGestureFilter` (свайпы между разделами)
- [ ] P2 **Свои уведомления сервера** - `ServerNotification` (аналог - свой канал обновлений)

## 7. Инфраструктура

- [x] P0 **API-слой VK API v5** - свой клиент поверх OkHttp: модели `api/*` [340 классов] переносить по мере необходимости (не все) — готово: `VKApi` (официальный UA, nohttps+sig, версионные перегрузки), модели пишутся под задачу
- [x] P0 **Мёртвые роуты → WebView** - через `LinkRedirActivity`-паттерн: роут не реализован → `m.vk.com/...` во встроенном WebView (`androidx.webkit`) — готово: `AuthWebViewActivity` как универсальный WebView-хост (видео-фолбэк, статьи, внешние ссылки, не-нативные объекты закладок)
- [ ] P1 **Локальная БД** - `data/*`, `orm/*` (vk-orm) → Room или свой SQLite-кеш друзей/групп/диалогов
- [x] P1 **Автообновление приложения** - `CaffeineOTA` → проверка GitHub Releases + скачивание APK — готово: `UpdateChecker`/`UpdateInstaller` (чек при запуске + из настроек, PackageInstaller-сессия с фолбэком DownloadManager)
- [ ] P2 **Синхронизация контактов** - `ContactsSyncAdapterService` (скорее DROP)
- [ ] P2 **Шаринг в VK из других приложений** - `SendActivity`, `VkChooserTargetService`
- [ ] DROP Firebase Analytics, Flurry, Facebook SDK, старый GCM, MoPub, BillingActivity, HockeyApp

## 8. UI-кит из оригинала

- [ ] P1 **UsableRecyclerView** + базовые ячейки - `ui/` [442 класса] переносить точечно по мере надобности
- [x] P1 **Шрифтовая система** - `MediumBold` (sans-serif-medium), размеры из `dimens.xml` — готово: sans-serif-medium в теме и layouts всех экранов
- [ ] P2 **Анимации** - `com/daimajia` (AndroidViewAnimations), переходы `anim/view_transition_*`

## Порядок работы (предложение)

1. Фаза C - фирменные фичи Coffee поверх готового LongPoll: нечиталка / скрытый набор / невидимка (P1)
2. Слежка (spy-события друзей: выход в сеть, прочтение)
3. Обсуждения групп (board.*), стикеры-клавиатура, GIF-просмотр
4. Пин-код, AMOLED, пользовательская сортировка меню, дни рождения, мультиаккаунт
5. В паркинге до повторных жалоб: автопереход аудио-треков, фоновые push-уведомления
