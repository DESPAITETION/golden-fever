# Golden Fever (Золотая лихорадка)

Многопользовательская игра на сетке 10x10: Clojure (STM + Sockets/WebSockets), Prolog (DCG + A*) и функциональный веб-клиент.

## Структура
- `server/` — сервер на Clojure (`net.clj` — сеть/парсер, `game.clj` — мир и STM, `core.clj` — точка входа).
- `bot/` — бот на SWI-Prolog (DCG + A*).
- `client/` — веб-клиент (HTML/JS + WebSockets).

## Протокол обмена сообщениями

### Команды клиента и бота → сервер
- `join <name>` — вход в игру
- `go north` / `go south` / `go east` / `go west` — шаг на одну клетку
- `status` — запрос полного состояния карты

### Ответы и рассылки сервера → клиенты
- `Wall is at <x> <y>.`
- `Coin is at <x> <y>.`
- `Player <name> is at <x> <y> with <n> coins.`
- `<name> moved to <x> <y>.`
- `<name> took coin at <x> <y>.`
- `Game over. Winner is <name>.`

## Ветки команды
- `feat/server-net` — сеть и протокол
- `feat/server-stm` — игровая логика и STM
- `feat/prolog-bot` — бот на Prolog
- `feat/web-client` — веб-клиент