(() => {
  "use strict";
  const SIZE = 10;
  const directions = { north: [0, -1], south: [0, 1], east: [1, 0], west: [-1, 0] };
  const state = { socket: null, joined: false, name: "", walls: new Set(), coins: new Set(), players: new Map(), log: [] };
  const $ = (selector) => document.querySelector(selector);
  const board = $("#board");
  const keyOf = (x, y) => `${x},${y}`;
  const escapeHtml = (value) => String(value).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);

  function renderBoard() {
    const fragment = document.createDocumentFragment();
    for (let y = 0; y < SIZE; y += 1) {
      for (let x = 0; x < SIZE; x += 1) {
        const key = keyOf(x, y);
        const cell = document.createElement("div");
        cell.className = "cell";
        cell.setAttribute("role", "gridcell");
        cell.setAttribute("aria-label", `Клетка ${x}, ${y}`);
        if (state.walls.has(key)) cell.classList.add("wall");
        if (state.coins.has(key)) cell.classList.add("coin");
        const occupants = [...state.players.values()].filter((p) => p.x === x && p.y === y);
        if (occupants.length) {
          const token = document.createElement("span");
          token.className = `player-token${occupants.some((p) => p.name !== state.name) ? " other" : ""}`;
          token.textContent = occupants.length > 1 ? String(occupants.length) : occupants[0].name.slice(0, 1).toUpperCase();
          token.title = occupants.map((p) => p.name).join(", ");
          cell.append(token);
        }
        fragment.append(cell);
      }
    }
    board.replaceChildren(fragment);
    renderPlayers();
  }

  function renderPlayers() {
    const players = [...state.players.values()].sort((a, b) => b.coins - a.coins || a.name.localeCompare(b.name));
    $("#player-count").textContent = String(players.length);
    $("#my-score").textContent = String(state.players.get(state.name)?.coins ?? 0);
    const list = $("#players-list");
    if (!players.length) { list.innerHTML = '<li class="empty-state">Пока никого нет</li>'; return; }
    list.innerHTML = players.map((p) => `<li><span class="player-name"><i class="player-dot"></i>${escapeHtml(p.name)}${p.name === state.name ? " (вы)" : ""}</span><span class="player-score">${p.coins} ●</span></li>`).join("");
  }

  function log(message) {
    const box = $("#game-log");
    box.querySelector(".log-empty")?.remove();
    const row = document.createElement("p");
    const time = document.createElement("time");
    time.textContent = new Intl.DateTimeFormat("ru", { hour: "2-digit", minute: "2-digit", second: "2-digit" }).format(new Date());
    row.append(time, document.createTextNode(message));
    box.append(row);
    box.scrollTop = box.scrollHeight;
  }

  function setConnection(status, label) { $("#connection-light").className = `light ${status}`; $("#connection-label").textContent = label; }
  function send(command) {
    if (!state.socket || state.socket.readyState !== WebSocket.OPEN) { log("Сначала подключитесь к серверу."); return; }
    state.socket.send(command);
  }
  function connect() {
    if (state.socket && [WebSocket.OPEN, WebSocket.CONNECTING].includes(state.socket.readyState)) return;
    const configured = new URLSearchParams(location.search).get("server") || localStorage.getItem("golden-fever-server") || "ws://localhost:8080";
    let socket;
    try { socket = new WebSocket(configured); } catch { setConnection("error", "Неверный адрес сервера"); log("Не удалось открыть WebSocket. Проверьте адрес сервера."); return; }
    state.socket = socket;
    setConnection("", "Подключение…");
    socket.addEventListener("open", () => { setConnection("online", "На связи"); log(`Подключено к ${configured}`); if (state.joined) { send(`join ${state.name}`); send("status"); } });
    socket.addEventListener("message", (event) => String(event.data).split(/\r?\n/).filter(Boolean).forEach(handleMessage));
    socket.addEventListener("error", () => { setConnection("error", "Ошибка соединения"); log("Не удалось связаться с сервером."); });
    socket.addEventListener("close", () => { setConnection("", "Не подключено"); log("Соединение закрыто."); });
  }

  function handleMessage(message) {
    let match;
    if ((match = message.match(/^Wall is at (\d+) (\d+)\.$/i))) state.walls.add(keyOf(+match[1], +match[2]));
    else if ((match = message.match(/^Coin is at (\d+) (\d+)\.$/i))) state.coins.add(keyOf(+match[1], +match[2]));
    else if ((match = message.match(/^Player (.+) is at (\d+) (\d+) with (\d+) coins?\.$/i))) state.players.set(match[1], { name: match[1], x: +match[2], y: +match[3], coins: +match[4] });
    else if ((match = message.match(/^(.+) moved to (\d+) (\d+)\.$/i))) { const p = state.players.get(match[1]) || { name: match[1], coins: 0 }; p.x = +match[2]; p.y = +match[3]; state.players.set(match[1], p); }
    else if ((match = message.match(/^(.+) took coin at (\d+) (\d+)\.$/i))) { state.coins.delete(keyOf(+match[2], +match[3])); const p = state.players.get(match[1]); if (p) p.coins += 1; }
    else if ((match = message.match(/^Game over\. Winner is (.+)\.$/i))) log(`Игра окончена. Победитель: ${match[1]}.`);
    log(message);
    renderBoard();
  }

  $("#join-form").addEventListener("submit", (event) => {
    event.preventDefault();
    const name = $("#player-name").value.trim();
    if (!name) return;
    state.name = name;
    state.joined = true;
    connect();
    if (state.socket?.readyState === WebSocket.OPEN) { send(`join ${name}`); send("status"); }
    $("#join-button").textContent = "В игре";
  });
  $("#command-form").addEventListener("submit", (event) => { event.preventDefault(); const input = $("#command-input"); const command = input.value.trim(); if (!command) return; send(command); log(`> ${command}`); input.value = ""; });
  $("#clear-log").addEventListener("click", () => { $("#game-log").innerHTML = '<p class="log-empty">Здесь появятся события игры.</p>'; });
  document.querySelectorAll("[data-direction]").forEach((button) => button.addEventListener("click", () => send(`go ${button.dataset.direction}`)));
  document.addEventListener("keydown", (event) => { if (event.altKey || event.ctrlKey || event.metaKey || /INPUT|TEXTAREA/.test(document.activeElement.tagName)) return; const key = event.key.toLowerCase(); const direction = { w: "north", a: "west", s: "south", d: "east", arrowup: "north", arrowleft: "west", arrowdown: "south", arrowright: "east" }[key]; if (direction) { event.preventDefault(); send(`go ${direction}`); } });
  renderBoard();
})();
