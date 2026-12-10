# Сторонние файлы в site/vendor

Сайт не собирается и ничего не тянет с CDN: все библиотеки лежат рядом со страницей.

| Файл | Версия | Лицензия | Откуда |
| --- | --- | --- | --- |
| `gsap.min.js`, `ScrollTrigger.min.js`, `SplitText.min.js` | 3.15.1 | GreenSock Standard «No Charge» License | https://gsap.com/standard-license, https://github.com/greensock/GSAP |
| `lenis.min.js` | 1.3.30 | MIT, текст в `lenis-LICENSE` | https://github.com/darkroom-engineering/lenis |

Шрифты Unbounded и Onest лежат в `assets/fonts` под SIL Open Font License 1.1, тексты лицензий там же. Roboto там же, под Apache License 2.0 (`LICENSE-Roboto.txt`): два вариативных файла с осью веса 100-900, на Android страница берёт системный Roboto и их не качает.

Обновление: взять файлы из npm-пакетов через jsDelivr (`https://cdn.jsdelivr.net/npm/<пакет>@<версия>/dist/<файл>`), версию Lenis записать в `lenis-VERSION.txt`.
