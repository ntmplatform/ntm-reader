# NTM Reader → Google Play: задачи за програмиста

Проучване към 07.12.2026, по официалните страници на Google (връзките са в края).
Публикуваме като **фирма** (organization account) в Google Play Console.

Документът има три части:

- **A. Сайтът ntmplatform.com** — за програмиста на сайта.
- **B. Приложението** — за програмиста на NTM Reader (може да се даде на Claude Code в папката KRASIMIRA).
- **C. Акаунтът в Play Console** — прави го собственикът, тук е само за контекст.

Готови файлове в тази папка:

- `privacy-policy-bg.md` и `privacy-policy-en.md` — текстът на политиката за поверителност. Полетата в [СКОБИ] се попълват от собственика.
- `../design/lyra_icon_512.png` и `../design/lyra_feature_1024x500.png` — иконата и банерът за магазина.

---

## A. Сайтът ntmplatform.com

### A1. Google трябва да може да отваря сайта (задължително)

**Защо.** При фирмен акаунт Google изисква уебсайтът на фирмата да е потвърден чрез Google Search Console. Адресът на политиката за поверителност трябва да е публичен и да се отваря без грешки. Проверката при одобрение се прави автоматично от сървърите на Google. Ако те получат 403, таймаут или CAPTCHA, приложението се отхвърля с „невалидна политика за поверителност“.

**Какво проверихме:**

- `robots.txt` разрешава всичко за `User-agent: *` и спира само ботове за обучение на ИИ (GPTBot, ClaudeBot, Google-Extended и др.). Това е наред: `Google-Extended` не е Googlebot и не засяга търсенето и Play. **Не махайте** `Allow: /` за всички.
- Сайтът се отваря от обикновен браузър и от външен четец, тоест не е изцяло недостъпен. Ако Googlebot не го отваря, причината почти сигурно е **блокиране по User-Agent или по IP** на сървъра.
- Търсене `site:ntmplatform.com` в Google не връща нищо, тоест сайтът още не е индексиран.

**Какво да направи програмистът:**

1. В Search Console отворете **URL Inspection → Test live URL** за `https://ntmplatform.com/en/` и вижте точната грешка.
2. Прегледайте всичко, което може да спира ботове:
   - правила в nginx/Apache по User-Agent, например `if ($http_user_agent ~* bot)` → `return 403`;
   - fail2ban, CrowdSec, rate limiting;
   - гео блокиране (например „само България“) — сървърите на Google са в САЩ;
   - Cloudflare или друг WAF: „Bot Fight Mode“, „Under Attack“, правила с JS challenge;
   - защитна стена на хостинга.

   Googlebot, AdsBot-Google, Google-InspectionTool и `Google-Read-Aloud`/`APIs-Google` трябва да получават **200** без JavaScript предизвикателство. Ако има бял списък, ползвайте официалните IP диапазони на Google ([Verify Googlebot](https://developers.google.com/search/docs/crawling-indexing/verifying-googlebot)), а не само User-Agent.
3. Проверете и честите технически причини:
   - запис AAAA (IPv6) към сървър, който не слуша на IPv6;
   - непълна верига на SSL сертификата;
   - пренасочвания в цикъл между http/https или www/без www;
   - `X-Robots-Tag: noindex` или `<meta name="robots" content="noindex">`.
4. Тест от сървъра:
   ```bash
   curl -sI -A "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)" https://ntmplatform.com/en/
   ```
   Очаквано: `HTTP/2 200`. Окончателната проверка обаче е Live test-ът в Search Console, защото там заявката идва от истинските IP адреси на Google.
5. В Search Console подайте `https://ntmplatform.com/sitemap.xml` и проверете, че страниците минават.

### A2. Потвърждение на домейна в Search Console (задължително)

- Добавете property тип **Domain** за `ntmplatform.com` и го потвърдете с **DNS TXT запис**. Този метод работи и при блокирани ботове, но A1 пак трябва да се оправи заради политиката.
- Използвайте **същия Google акаунт**, с който е създаден Play Console акаунтът. Тогава заявката от Play Console се одобрява автоматично. Иначе собственикът в Search Console трябва ръчно да я одобри.

### A3. Нови страници за NTM Reader (задължително)

Изисквания на Google към страницата с политиката:

- публичен, работещ адрес, **не PDF**, без вход, без гео блокиране;
- банерът за бисквитки не трябва да скрива текста;
- ясно озаглавена „Политика за поверителност“ / „Privacy Policy“;
- да съдържа името на приложението или името на разработчика точно както е в магазина;
- да съдържа контакт за въпроси за поверителността;
- да описва какви данни се събират, как се ползват и с кого се споделят;
- да описва сигурността, колко време се пазят данните и как се изтриват.

Готовият текст отговаря на тези изисквания.

Страници за създаване (статичен HTML в стила на сайта, като останалите /bg/ и /en/):

| Адрес | Съдържание |
|---|---|
| `/en/ntm-reader/privacy-policy/` | `privacy-policy-en.md` → **този адрес се въвежда в Play Console** |
| `/bg/ntm-reader/poveritelnost/` | `privacy-policy-bg.md` → този адрес се отваря от приложението |
| `/en/ntm-reader/` и `/bg/ntm-reader/` | Кратка страница за приложението: описание, бутон „Изтегли от Google Play“ (след публикуване), имейл за поддръжка, линк към политиката. Не е задължителна, но помага при проверката на Google. |

Двете езикови версии на политиката да се свързват една с друга. Страниците да се добавят в `sitemap.xml` и в долния колонтитул на сайта.

### A4. Данни за фирмата на сайта (силно препоръчително)

В момента нито „За нас“, нито общата политика за поверителност съдържат юридическото име, ЕИК и адрес.

- Google сверява фирмата в Play Console (име, адрес, D-U-N-S) със сайта и политиката.
- Освен това Законът за електронната търговия (чл. 4) и GDPR (чл. 13) изискват тези данни да са на сайта.

Добавете ги в долния колонтитул или на страница „Контакти“ и в **общата** `/bg/privacy-policy/` и `/en/privacy-policy/`.

---

## B. Приложението (папка KRASIMIRA)

Проверено в кода и в `NTM Reader-1.1.apk`:

- targetSdk 37 и minSdk 26 са наред. От 31.08.2026 новите приложения трябва да са с target поне API 36.
- Всички `.so` библиотеки (arm64-v8a и x86_64) са с 16 KB подравняване на ELF сегментите.
- `allowBackup=false`.
- Няма реклами и няма analytics библиотеки.

### B1. Release пакет (задължително)

1. Създайте **upload key** (keystore извън проекта, с пароли извън git) и подписване в `build.gradle.kts` чрез `signingConfigs` и `local.properties`/променливи на средата.
2. В Play Console включете **Play App Signing**: Google държи ключа за подписване, вие — само upload ключа.
3. Включете `isMinifyEnabled = true` и `isShrinkResources = true` за release. Добавете ProGuard правила за JNI класовете: ONNX Runtime, Sherpa-ONNX, MuPDF, Tesseract4Android, Tink, PDFBox, собствените `DjvuNative`/`MobiNative`, Room, WorkManager. После пуснете **всички тестове върху release сборка**, защото R8 често чупи JNI.
4. Пакетът е **AAB**: `./gradlew bundleRelease`. Google не приема APK за нови приложения.
5. **Размер.** Лимитът е 200 MB компресиран размер на base модула за едно устройство. Debug APK-то е 204 MB, но съдържа двете архитектури и неоптимизиран код (~70 MB `.dex`). В AAB всеки телефон тегли само своята архитектура, а R8 ще намали кода, така че вероятно ще е под лимита. Проверете с:
   ```bash
   bundletool build-apks --bundle=app-release.aab --output=lyra.apks
   bundletool get-size total --apks=lyra.apks
   ```
   Само ако размерът е над 200 MB: изнесете моделите на „Глас БГ“ (`assets/bgmtts`, ~33 MB) в install-time asset pack (Play Asset Delivery).
6. `versionCode` да расте при всяко качване.
7. **16 KB:** проверете и подравняването в ZIP-а на release пакета:
   ```bash
   zipalign -c -P 16 -v 4 app-release.apk
   ```
   Пуснете приложението на емулатор с Android 15+ и 16 KB page size.

### B2. Политика и данни в приложението (задължително)

- В приложението трябва да има линк към политиката. `PRIVACY_URL` в `ReaderSettings.kt` да стане `https://ntmplatform.com/bg/ntm-reader/poveritelnost/`. Сега сочи към `/en/about/`, а това не е политика.
- Онлайн гласовете изпращат текст към Microsoft, Google, ElevenLabs. Препоръка: при **първия** избор на онлайн глас покажете кратко съобщение: „Текстът ще се изпраща към <услуга> за озвучаване“ с бутони „Продължи“ и „Откажи“. Това е добре за Data safety и за прегледа.

### B3. Декларации в Play Console → App content (задължително)

Програмистът подготвя отговорите и видеата, собственикът ги въвежда.

| Декларация | Отговор за NTM Reader |
|---|---|
| Privacy policy | `https://ntmplatform.com/en/ntm-reader/privacy-policy/` |
| Ads | Няма реклами |
| App access | Всичко е достъпно без вход |
| Content rating (IARC) | Попълнете въпросника честно. Приложението позволява сваляне на книги от външни каталози; потребителите не общуват помежду си. |
| Target audience | **13+** или по-висока (не включвайте под 13, иначе важат правилата за деца — Families policy) |
| News / Health / Financial / Government | Не |
| **Foreground services** | `mediaPlayback` (PlaybackService) и `dataSync` (WorkManager за сваляния). За **всеки тип** е нужен линк към кратко видео (YouTube, unlisted), което показва как потребителят пуска четене и как екранът се заключва, а звукът продължава; и как започва сваляне от „Читанка“ или „Офлайн звук“. |
| Data safety | Виж B4 |

### B4. Чернова за Data safety (за проверка от собственика)

- **Събира ли приложението данни?** Да — само когато потребителят избере онлайн глас:
  - тип „**Other user-generated content**“ (текст на откъса);
  - обработва се **ефимерно**;
  - **по избор** на потребителя;
  - цел „**App functionality**“;
  - **шифрован при пренос** — да.
- **Споделя ли данни?** Не. Изпращането към услуга, която потребителят сам е избрал, не се брои за споделяне — проверете в [помощната статия за Data safety](https://support.google.com/googleplay/android-developer/answer/10787469).
- **Може ли потребителят да поиска изтриване?** Няма профили, разработчикът не пази данни, всичко се трие от приложението или с „Изчистване на данните“.
- Ако се добави Firebase, Crashlytics или каквато и да е аналитика, формата и политиката трябва да се обновят **преди** качването.

### B5. Магазинна страница (задължително)

| Елемент | Изискване | Статус |
|---|---|---|
| Име | до 30 знака. Предложение: „NTM Reader — книги на глас“. Проверете за съвпадения с други приложения в Play. | |
| Кратко описание | до 80 знака | |
| Пълно описание | до 4000 знака, на български и английски | |
| Икона | 512×512 PNG, 32-bit | готова |
| Feature graphic | 1024×500 PNG/JPG | готова |
| Снимки от телефона | минимум 2 (препоръка 4–8), от новия дизайн, 1080×1920 или повече | |
| Категория | Books & Reference | |
| Имейл за поддръжка | с домейна на фирмата | |
| Уебсайт | `https://ntmplatform.com/en/ntm-reader/` | |

### B6. Рискове, които могат да доведат до отказ или спиране (решение на собственика)

1. **Microsoft „Калина/Борислав“** се ползват през неофициалния интерфейс на Edge Read Aloud (по `edge-tts`). Това не е публичен API с лиценз за трети приложения и Microsoft може да го спре. Може да се счете и за нарушение на условия за ползване. Препоръка: за Play версията махнете този двигател или го оставете само в APK версията извън магазина. Официалната алтернатива е Azure с ключ.
2. **Лицензи с отворен код.** MuPDF е под **AGPL-3.0**, а DjVuLibre и eSpeak NG — под **GPL**. Разпространението в Google Play е разпространение по смисъла на тези лицензи. Целият код на приложението трябва да се предлага под съвместим лиценз (например публичен репозиторий под GPL-3.0/AGPL-3.0), с линк в „За приложението“. Алтернативите са търговски лиценз от Artifex за MuPDF или замяна на библиотеките. Това е **правен въпрос** — преди публикуване да се реши съзнателно.
3. **Съдържание от „Читанка“.** Приложението сваля по желание на потребителя. Да се пази текстът „Книгите се предоставят от chitanka.info“ и да не се внушава, че NTM Reader е свързана с Читанка.
4. **Името „NTM Reader“** — проверете в Play и в регистрите за търговски марки (EUIPO, Патентно ведомство).

### B7. Преди изпращане за преглед

- Качете в **Internal testing** и проверете **Pre-launch report** (сривове, достъпност, сигурност) и Android vitals.
- Фирмените акаунти **не** са задължени да правят 14-дневен затворен тест с 12 тестери. Това важи само за лични акаунти, създадени след 13.11.2023. Все пак 1–2 седмици вътрешен тест са препоръчителни.

---

## C. Акаунтът в Play Console (собственикът)

- **Тип акаунт:** Organization. Нужни са:
  - **D-U-N-S номер** — безплатен, но може да отнеме седмици; юридическото име и адресът да съвпадат точно с Търговския регистър;
  - официален документ на фирмата и лична карта;
  - проверен телефон и имейл на фирмата (не личен и не общ);
  - потвърден уебсайт (A2).
- Таксата за регистрация е еднократна (около 25 USD — точната сума се вижда при регистрацията).
- **Trader status (DSA):** фирмата е „търговец“. Декларира се в Play Console → Account details. Срок за съществуващи акаунти — **01.02.2027**, за нови — при създаване. **От 01.03.2027** адресът, телефонът и имейлът на търговците се показват публично в Google Play по целия свят.
- **Target API:** всяка година около 31 август Google вдига минималния target. Следващото вдигане (API 37) да се провери до 08.2027.

---

## Източници

- [Website verification (Play Console)](https://support.google.com/googleplay/android-developer/answer/13205715)
- [Required information for organization accounts](https://support.google.com/googleplay/android-developer/answer/10840893)
- [User Data policy (privacy policy requirements)](https://support.google.com/googleplay/android-developer/answer/10144311)
- [Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469)
- [Target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
- [Support 16 KB page sizes](https://developer.android.com/guide/practices/page-sizes)
- [App size limits](https://support.google.com/googleplay/android-developer/answer/9859372)
- [Foreground service declarations](https://support.google.com/googleplay/android-developer/answer/13392821)
- [Testing requirements for personal accounts](https://support.google.com/googleplay/android-developer/answer/14151465)
- [Trader status declaration (DSA)](https://support.google.com/googleplay/android-developer/answer/17594752)
- [Verifying Googlebot](https://developers.google.com/search/docs/crawling-indexing/verifying-googlebot)
