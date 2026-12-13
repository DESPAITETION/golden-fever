# Golden Fever — веб-клиент

Откройте `index.html` в браузере. По умолчанию клиент подключается к `ws://localhost:8080`.

Для другого адреса можно передать параметр в URL: `index.html?server=ws://localhost:8080`. Перед первым подключением введите имя игрока.

Клиент отправляет текстовые команды `join <name>`, `status` и `go north|south|east|west`. Для ручной команды есть поле в нижней части панели сообщений. Перемещение доступно по WASD, стрелкам или экранным кнопкам.

Клиент ожидает строки состояния в формате из корневого README: `Wall is at x y.`, `Coin is at x y.`, `Player <name> is at x y with n coins.`, `<name> moved to x y.`, `<name> took coin at x y.` и `Game over. Winner is <name>.`. Сообщение может содержать несколько строк.

Если браузер блокирует WebSocket при открытии страницы через `file://`, запустите в корне проекта `python -m http.server 8000` и откройте `http://localhost:8000/client/`.
