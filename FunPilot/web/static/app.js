"use strict";
/* FunPilot — веб-панель. Чистый JS без сборки. */

const $ = (s, el = document) => el.querySelector(s);
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const money = (n) => (Math.round((n || 0) * 100) / 100).toLocaleString("ru-RU") + " ₽";
const fmtTime = (ts) => { if (!ts) return ""; const d = new Date(ts * 1000), now = new Date();
  const hm = d.toLocaleTimeString("ru-RU", { hour: "2-digit", minute: "2-digit" });
  return d.toDateString() === now.toDateString() ? hm : d.toLocaleDateString("ru-RU", { day: "2-digit", month: "2-digit" }) + " " + hm; };
const ago = (ts) => { if (!ts) return "—"; let s = Math.max(0, Date.now() / 1000 - ts);
  if (s < 60) return Math.round(s) + " сек"; s /= 60; if (s < 60) return Math.round(s) + " мин"; s /= 60;
  if (s < 48) return Math.floor(s) + " ч " + Math.round((s % 1) * 60) + " мин"; return Math.floor(s / 24) + " дн"; };

const I = { // иконки (Material Symbols, упрощённые пути)
  home: "M4 21V9l8-6 8 6v12h-6v-7h-4v7z",
  chat: "M4 4h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H7l-5 4V6a2 2 0 0 1 2-2zm3 5v2h10V9zm0 4v2h7v-2z",
  orders: "M7 4V2h10v2h3a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1zm0 2H5v14h14V6h-2v2H7zm2-2v2h6V4zm-1 7h8v2H8zm0 4h6v2H8z",
  stock: "M12 2 3 7v10l9 5 9-5V7zm0 2.3L18.6 8 12 11.7 5.4 8zM5 9.7l6 3.4v6.6l-6-3.3zm8 10v-6.6l6-3.4v6.7z",
  bolt: "M11 21h-1l1-7H6.5c-.9 0-.4-.8-.4-.8L13 3h1l-1 7h4.5c.5 0 .7.3.5.8z",
  log: "M4 5h16v2H4zm0 6h16v2H4zm0 6h10v2H4z",
  gear: "M19.4 13a7.8 7.8 0 0 0 0-2l2.1-1.6-2-3.5-2.5 1a7.6 7.6 0 0 0-1.7-1L15 3h-4l-.4 2.9a7.6 7.6 0 0 0-1.7 1l-2.5-1-2 3.5L6.6 11a7.8 7.8 0 0 0 0 2l-2.1 1.6 2 3.5 2.5-1a7.6 7.6 0 0 0 1.7 1L11 21h4l.4-2.9a7.6 7.6 0 0 0 1.7-1l2.5 1 2-3.5zM13 15.5a3.5 3.5 0 1 1 0-7 3.5 3.5 0 0 1 0 7z",
  play: "M8 5v14l11-7z", stop: "M6 6h12v12H6z", restart: "M12 5V2L7 6l5 4V7a5 5 0 1 1-5 5H5a7 7 0 1 0 7-7z",
  up: "M4 12l1.4 1.4L11 7.8V20h2V7.8l5.6 5.6L20 12l-8-8z", plus: "M11 5h2v6h6v2h-6v6h-2v-6H5v-2h6z",
  edit: "M3 17.2V21h3.8l11-11-3.8-3.8zM20.7 7a1 1 0 0 0 0-1.4l-2.3-2.3a1 1 0 0 0-1.4 0l-1.8 1.8 3.8 3.8z",
  del: "M6 19a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2V7H6zM19 4h-3.5l-1-1h-5l-1 1H5v2h14z",
  send: "M2 21l21-9L2 3v7l15 2-15 2z", back: "M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20z",
  box: "M20 6h-4V4l-2-2h-4L8 4v2H4v14h16zM10 4h4v2h-4z",
};
const icon = (n) => `<svg viewBox="0 0 24 24"><path d="${I[n]}"/></svg>`;

const NAV = [
  ["home", "Главная", "home"], ["chats", "Чаты", "chat"], ["orders", "Заказы", "orders"],
  ["stock", "Склад", "stock"], ["rules", "Ответы", "bolt"], ["log", "Журнал", "log"], ["settings", "Настройки", "gear"],
];
const STATE_TEXT = { online: "Онлайн", starting: "Запуск…", reconnecting: "Переподключение", error: "Ошибка", stopped: "Остановлен" };

let S = { status: null, settings: null, route: "home", timer: null, chat: null, ordersFilter: "", ordersQ: "" };

/* ------------------------------------------------------------ API */
async function api(path, opts = {}) {
  const o = { method: opts.method || "GET", headers: {}, credentials: "same-origin" };
  if (opts.body !== undefined) { o.headers["Content-Type"] = "application/json"; o.body = JSON.stringify(opts.body); }
  const r = await fetch(path, o);
  let data = null; try { data = await r.json(); } catch { /* пусто */ }
  if (r.status === 401 && !path.startsWith("/api/login")) { showAuth(false); throw new Error("Нужно войти"); }
  if (!r.ok) throw new Error((data && data.error) || "Ошибка " + r.status);
  return data;
}
const post = (p, b = {}) => api(p, { method: "POST", body: b });
function toast(text, err = false) {
  const t = document.createElement("div"); t.className = "toast" + (err ? " err" : ""); t.textContent = text;
  $("#toasts").appendChild(t); setTimeout(() => t.remove(), err ? 5000 : 2600);
}
async function act(fn, okText) { try { const r = await fn(); if (okText) toast(okText); return r; } catch (e) { toast(e.message, true); throw e; } }

/* ------------------------------------------------------------ вход */
async function boot() {
  const a = await api("/api/auth");
  if (a.logged) return startApp();
  showAuth(a.setup);
}
function showAuth(setup) {
  $("#app").classList.add("hidden"); $("#auth").classList.remove("hidden");
  $("#auth-hint").textContent = setup ? "Первый запуск: придумай пароль для панели" : "Войди в панель";
  $("#auth-btn").textContent = setup ? "Создать пароль" : "Войти";
  $("#auth-pass2").classList.toggle("hidden", !setup);
  $("#auth-pass").autocomplete = setup ? "new-password" : "current-password";
  $("#auth-form").onsubmit = async (e) => {
    e.preventDefault(); $("#auth-err").textContent = "";
    const p = $("#auth-pass").value;
    try {
      if (setup) { if (p !== $("#auth-pass2").value) throw new Error("Пароли не совпадают"); await post("/api/setup", { password: p }); }
      else await post("/api/login", { password: p });
      $("#auth-pass").value = $("#auth-pass2").value = ""; startApp();
    } catch (err) { $("#auth-err").textContent = err.message; }
  };
}
function startApp() {
  $("#auth").classList.add("hidden"); $("#app").classList.remove("hidden");
  $("#nav").innerHTML = `<img src="/static/icon.svg" class="logo" alt="">` + NAV.map(([id, name, ic]) =>
    `<button class="nav-btn" data-r="${id}" id="nav-${id}"><span class="pill">${icon(ic)}</span>${name}</button>`).join("");
  $("#nav").onclick = (e) => { const b = e.target.closest(".nav-btn"); if (b) location.hash = "#/" + b.dataset.r; };
  window.onhashchange = route; route(); setInterval(refreshStatus, 5000); refreshStatus();
}
async function refreshStatus() {
  try { S.status = await api("/api/status"); } catch { return; }
  const b = S.status.bot, chip = $("#chip");
  chip.className = "status-chip st-" + b.state;
  $("#chip-text").textContent = (b.demo ? "Демо · " : "") + (STATE_TEXT[b.state] || b.state);
  const pend = S.status.stats.pending, nb = $("#nav-orders");
  nb.querySelector(".badge")?.remove(); if (pend) nb.insertAdjacentHTML("beforeend", `<span class="badge">${pend}</span>`);
  if (S.route === "home") renderHome();
}

/* ------------------------------------------------------------ роутер */
function route() {
  const r = (location.hash.replace("#/", "") || "home").split("/")[0];
  S.route = NAV.some((n) => n[0] === r) ? r : "home";
  document.querySelectorAll(".nav-btn").forEach((b) => b.classList.toggle("active", b.dataset.r === S.route));
  $("#title").textContent = NAV.find((n) => n[0] === S.route)[1];
  clearInterval(S.timer); S.timer = null;
  const v = $("#view"); v.innerHTML = "";
  ({ home: renderHome, chats: viewChats, orders: viewOrders, stock: viewStock, rules: viewRules, log: viewLog, settings: viewSettings })[S.route](v);
}

/* ------------------------------------------------------------ главная */
function renderHome() {
  const v = $("#view"); if (S.route !== "home") return;
  if (!S.status) { v.innerHTML = `<div class="empty">Загрузка…</div>`; return; }
  const { bot: b, stats: st, days, low_stock, events } = S.status;
  const max = Math.max(1, ...days.map((d) => d.sum));
  const running = ["online", "starting", "reconnecting"].includes(b.state);
  v.innerHTML = `<div class="stack">
    ${b.demo ? `<div class="banner"><b>Демо-режим.</b><span class="grow">На FunPay ничего не отправляется. Добавь golden_key в настройках, чтобы бот заработал по-настоящему.</span>
      <button class="btn sm" id="sim-msg">${icon("chat")}Сообщение</button><button class="btn sm filled" id="sim-order">${icon("orders")}Заказ</button></div>` : ""}
    ${b.state === "error" ? `<div class="banner err"><b>Бот остановлен:</b><span class="grow">${esc(b.error)}</span><a class="btn sm" href="#/settings">Настройки</a></div>` : ""}
    <div class="card hero">
      <div class="avatar">${esc((b.username || "?")[0].toUpperCase())}</div>
      <div class="grow"><div class="big">${esc(b.username || "Не подключено")}</div>
        <div class="muted small">${STATE_TEXT[b.state] || b.state}${b.started_at && running ? " · работает " + ago(b.started_at) : ""}${b.last_poll ? " · обновлено " + ago(b.last_poll) + " назад" : ""}</div>
        ${b.error && b.state !== "error" ? `<div class="small" style="color:var(--warn)">${esc(b.error)}</div>` : ""}</div>
      <div class="row">
        ${running ? `<button class="btn" data-bot="stop">${icon("stop")}Стоп</button>` : `<button class="btn filled" data-bot="start">${icon("play")}Запустить</button>`}
        <button class="btn tonal" data-bot="restart">${icon("restart")}Перезапуск</button></div>
    </div>
    <div class="grid g4">
      ${tile("Сегодня", money(st.today.sum), st.today.count + " зак.")}
      ${tile("7 дней", money(st.week.sum), st.week.count + " зак.")}
      ${tile("30 дней", money(st.month.sum), st.month.count + " зак.")}
      ${tile("Баланс", b.balance ? money(b.balance.rub) : "—", b.balance ? "доступно " + money(b.balance.rub_available) : "обновится через пару минут")}
    </div>
    <div class="grid g21">
      <div class="card"><h3>Выручка за 14 дней</h3><div class="chart">${days.map((d) =>
        `<div class="c"><div class="b" style="height:${Math.max(2, (d.sum / max) * 100)}%" data-tip="${d.date}: ${money(d.sum)} · ${d.count} зак."></div><div class="d">${d.date.slice(0, 2)}</div></div>`).join("")}</div></div>
      <div class="stack">
        <div class="card"><h3>Поднятие лотов <button class="btn sm tonal" data-bot="raise">${icon("up")}Сейчас</button></h3>
          ${b.categories.length ? `<div class="list">${b.categories.map((c) => `<div class="item"><span class="grow">${esc(c.name)}</span>
            <span class="tag">${c.next_raise ? (c.next_raise > Date.now() / 1000 ? "через " + ago(Date.now() / 1000 - (c.next_raise - Date.now() / 1000)) : "скоро") : "скоро"}</span></div>`).join("")}</div>`
            : `<div class="muted small">Категории появятся после подключения</div>`}</div>
        <div class="card"><h3>Склад</h3>${low_stock.length ? low_stock.map((l) =>
          `<div class="item"><span class="grow">${esc(l.name)}</span><span class="tag ${l.left ? "warn" : "err"}">${l.left} шт.</span></div>`).join("")
          : `<div class="muted small">Всего хватает 👌</div>`}
          ${st.pending ? `<a class="btn sm danger" href="#/orders" style="margin-top:10px">Не выдано: ${st.pending}</a>` : ""}</div>
      </div>
    </div>
    <div class="card"><h3>Последние события <a class="btn sm text" href="#/log">Весь журнал</a></h3>${evList(events)}</div>
  </div>`;
  v.querySelectorAll("[data-bot]").forEach((x) => x.onclick = () => act(() => post("/api/bot/" + x.dataset.bot),
    { start: "Бот запускается", stop: "Бот остановлен", restart: "Перезапуск…", raise: "Подниму лоты при следующем цикле" }[x.dataset.bot]).then(() => setTimeout(refreshStatus, 600)));
  $("#sim-msg")?.addEventListener("click", () => act(() => post("/api/demo/message"), "Покупатель написал — смотри «Чаты»").then(refreshStatus));
  $("#sim-order")?.addEventListener("click", () => act(() => post("/api/demo/order"), "Пришёл заказ — смотри «Заказы»").then(refreshStatus));
}
const tile = (l, v, s) => `<div class="card tile"><div class="label">${l}</div><div class="value">${v}</div><div class="sub">${s}</div></div>`;
const evList = (evs) => evs.length ? evs.map((e) => `<div class="ev"><span class="lv lv-${e.level}"></span><span class="t">${fmtTime(e.ts)}</span><span class="grow">${esc(e.text)}</span></div>`).join("")
  : `<div class="empty">Пока пусто</div>`;

/* ------------------------------------------------------------ чаты */
async function viewChats(v) {
  v.innerHTML = `<div class="chats ${S.chat ? "open" : ""}" id="chats">
    <div class="card chat-list" id="chat-list"><div class="empty">Загрузка…</div></div>
    <div class="card conv" id="conv"><div class="empty" style="margin:auto">Выбери чат слева</div></div></div>`;
  const rules = await api("/api/rules").catch(() => []);
  S.quick = rules.filter((r) => r.enabled).slice(0, 8);
  await loadChats(); if (S.chat) openChat(S.chat.id, S.chat.name);
  S.timer = setInterval(() => { loadChats(); if (S.chat) loadHistory(true); }, 6000);
}
async function loadChats() {
  const list = await api("/api/chats").catch(() => null); if (!list || S.route !== "chats") return;
  list.sort((a, b) => (b.unread - a.unread) || ((b.ts || 0) - (a.ts || 0)));
  $("#chat-list").innerHTML = list.length ? list.map((c) => `<div class="chat-row ${S.chat && S.chat.id == c.id ? "on" : ""}" data-id="${esc(c.id)}" data-name="${esc(c.name || "")}">
    <div class="av">${esc((c.name || "?")[0].toUpperCase())}</div><div class="grow"><div class="nm">${esc(c.name || c.id)} ${c.unread ? '<span class="unread"></span>' : ""}</div>
    <div class="ls">${c.mine ? "Вы: " : ""}${esc(c.last || "")}</div></div><span class="small muted">${fmtTime(c.ts)}</span></div>`).join("")
    : `<div class="empty">Сообщений пока нет.<br>Они появятся, когда покупатели напишут.</div>`;
  $("#chat-list").onclick = (e) => { const r = e.target.closest(".chat-row"); if (r) openChat(r.dataset.id, r.dataset.name); };
}
function openChat(id, name) {
  S.chat = { id, name }; $("#chats").classList.add("open");
  document.querySelectorAll(".chat-row").forEach((r) => r.classList.toggle("on", r.dataset.id == id));
  $("#conv").innerHTML = `<div class="conv-head"><button class="icon-btn" id="back">${icon("back")}</button><b class="grow">${esc(name || id)}</b>
      ${name ? `<a class="btn sm text" target="_blank" rel="noopener" href="https://funpay.com/chat/?node=${encodeURIComponent(id)}">На FunPay</a>` : ""}</div>
    <div class="msgs" id="msgs"><div class="empty">Загрузка…</div></div>
    <div class="composer">${S.quick.length ? `<div class="quick">${S.quick.map((r, i) => `<button class="chip" data-q="${i}">${esc(r.trigger.split("|")[0])}</button>`).join("")}</div>` : ""}
      <form class="row" id="send-form"><textarea id="msg-text" class="grow" placeholder="Сообщение…" rows="1"></textarea>
      <button class="btn filled" style="height:44px">${icon("send")}</button></form></div>`;
  $("#back").onclick = () => { S.chat = null; $("#chats").classList.remove("open"); };
  $("#conv").querySelectorAll("[data-q]").forEach((b) => b.onclick = () => { $("#msg-text").value = S.quick[b.dataset.q].response.replaceAll("$username", name || ""); $("#msg-text").focus(); });
  const send = async (e) => { e?.preventDefault(); const t = $("#msg-text").value.trim(); if (!t) return;
    await act(() => post(`/api/chats/${encodeURIComponent(id)}/send`, { text: t, name })); $("#msg-text").value = ""; loadHistory(); loadChats(); };
  $("#send-form").onsubmit = send;
  $("#msg-text").onkeydown = (e) => { if (e.key === "Enter" && !e.shiftKey) send(e); };
  loadHistory();
}
async function loadHistory(silent) {
  const c = S.chat; if (!c) return;
  const msgs = await api(`/api/chats/${encodeURIComponent(c.id)}?name=${encodeURIComponent(c.name || "")}`).catch(() => null);
  const box = $("#msgs"); if (!msgs || !box || S.chat !== c) return;
  const atBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 60;
  box.innerHTML = msgs.length ? msgs.map((m) => `<div class="msg ${m.system ? "sys" : m.mine ? "me" : ""}">${esc(m.text)}
    <div class="meta">${m.by_bot ? "🤖 бот" : m.mine ? "вы" : esc(m.author || "")}${m.ts ? " · " + fmtTime(m.ts) : ""}</div></div>`).join("") : `<div class="empty">Нет сообщений</div>`;
  if (!silent || atBottom) box.scrollTop = box.scrollHeight;
}

/* ------------------------------------------------------------ заказы */
const ORDER_ST = { paid: ["Оплачен", "pri"], closed: ["Закрыт", "ok"], refunded: ["Возврат", "err"] };
async function viewOrders(v) {
  v.innerHTML = `<div class="stack"><div class="row"><input id="oq" class="grow" placeholder="Поиск: номер, покупатель, товар" value="${esc(S.ordersQ)}" style="max-width:420px">
    <div class="chips" id="of">${[["", "Все"], ["paid", "Оплачены"], ["closed", "Закрыты"], ["refunded", "Возвраты"], ["problem", "Не выданы"]]
      .map(([k, n]) => `<button class="chip ${S.ordersFilter === k ? "on" : ""}" data-k="${k}">${n}</button>`).join("")}</div></div>
    <div class="card"><div class="list" id="olist"><div class="empty">Загрузка…</div></div></div></div>`;
  let t; $("#oq").oninput = (e) => { clearTimeout(t); t = setTimeout(() => { S.ordersQ = e.target.value; loadOrders(); }, 250); };
  $("#of").onclick = (e) => { const c = e.target.closest(".chip"); if (!c) return; S.ordersFilter = c.dataset.k;
    $("#of").querySelectorAll(".chip").forEach((x) => x.classList.toggle("on", x === c)); loadOrders(); };
  await loadOrders(); S.timer = setInterval(loadOrders, 10000);
}
async function loadOrders() {
  const list = await api(`/api/orders?q=${encodeURIComponent(S.ordersQ)}&status=${S.ordersFilter}`).catch(() => null);
  if (!list || S.route !== "orders") return;
  const demo = S.status?.bot.demo;
  $("#olist").innerHTML = list.length ? list.map((o) => { const [sn, sc] = ORDER_ST[o.status] || [o.status, ""];
    const dl = o.delivered === 1 ? `<span class="tag ok">выдан</span>` : o.delivered === -1 ? `<span class="tag err">не выдан</span>` : "";
    return `<div class="item"><div class="grow"><div class="row"><b class="mono">#${esc(o.id)}</b><span class="tag ${sc}">${sn}</span>${dl}</div>
      <div>${esc(o.description)}</div><div class="small muted">${esc(o.buyer)} · ${fmtTime(o.created_at)}${o.amount > 1 ? " · " + o.amount + " шт." : ""}</div>
      ${o.delivered_items ? `<details class="small"><summary class="muted">Что выдано</summary><pre class="code">${esc(o.delivered_items)}</pre></details>` : ""}</div>
      <div class="stack" style="align-items:flex-end;gap:6px"><b>${money(o.price)}</b>
      ${o.delivered !== 1 && o.status === "paid" ? `<button class="btn sm tonal" data-dl="${esc(o.id)}">${icon("box")}Выдать</button>` : ""}
      ${demo && o.status === "paid" ? `<button class="btn sm text" data-cf="${esc(o.id)}">Подтвердить (демо)</button>` : ""}</div></div>`; }).join("")
    : `<div class="empty">Заказов нет</div>`;
  $("#olist").onclick = async (e) => { const d = e.target.closest("[data-dl]"), c = e.target.closest("[data-cf]");
    if (d) await act(() => post(`/api/orders/${encodeURIComponent(d.dataset.dl)}/deliver`), "Товар выдан").catch(() => {});
    if (c) await act(() => post("/api/demo/confirm", { id: c.dataset.cf }), "Покупатель подтвердил заказ").catch(() => {});
    if (d || c) { loadOrders(); refreshStatus(); } };
}

/* ------------------------------------------------------------ склад */
async function viewStock(v) {
  v.innerHTML = `<div class="stack"><div class="row between"><p class="muted grow" style="margin:0">Каждая строка склада — одна единица товара (ключ, логин:пароль, ссылка). После оплаты бот берёт строки по порядку и отправляет покупателю.</p>
    <button class="btn filled" id="lot-add">${icon("plus")}Новый товар</button></div><div class="grid g2" id="lots"></div></div>`;
  $("#lot-add").onclick = () => lotDialog();
  await loadLots();
}
async function loadLots() {
  const lots = await api("/api/lots").catch(() => []);
  $("#lots").innerHTML = lots.length ? lots.map((l) => { const cls = l.left === 0 ? "zero" : l.left <= l.low_stock ? "low" : "";
    return `<div class="card"><h3><span class="row">${esc(l.name)} ${l.enabled ? "" : '<span class="tag">выкл</span>'}</span>
      <span class="row" style="gap:0"><button class="icon-btn" data-e="${l.id}" title="Изменить">${icon("edit")}</button><button class="icon-btn" data-x="${l.id}" title="Удалить">${icon("del")}</button></span></h3>
      <div class="small muted">Срабатывает, если в названии заказа есть: <b style="color:var(--text)">${esc(l.match)}</b></div>
      <div class="row between" style="margin:14px 0 6px"><span class="tile"><span class="value" style="font-size:24px">${l.left}</span> <span class="muted">шт. на складе</span></span>
      <span class="small muted">выдано: ${l.delivered}</span></div>
      <div class="bar ${cls}"><i style="width:${Math.min(100, l.left * 100 / Math.max(10, l.low_stock * 4))}%"></i></div>
      <div class="row" style="margin-top:14px"><button class="btn sm filled" data-s="${l.id}">${icon("plus")}Пополнить</button><span class="small muted">${l.per_order ? "1 шт. на заказ" : "по количеству в заказе"}</span></div></div>`; }).join("")
    : `<div class="card empty" style="grid-column:1/-1">Добавь первый товар для автовыдачи</div>`;
  $("#lots").onclick = (e) => { const b = e.target.closest("button"); if (!b) return; const l = lots.find((x) => x.id == (b.dataset.e || b.dataset.x || b.dataset.s));
    if (b.dataset.e) lotDialog(l); if (b.dataset.s) stockDialog(l);
    if (b.dataset.x && confirm(`Удалить «${l.name}» вместе со складом (${l.left} шт.)?`)) act(() => api("/api/lots/" + l.id, { method: "DELETE" }), "Удалено").then(loadLots); };
}
function dialog(html, onSubmit) {
  const d = $("#dlg"), f = $("#dlg-form"); f.innerHTML = html;
  f.querySelector("[data-cancel]")?.addEventListener("click", (e) => { e.preventDefault(); d.close(); });
  f.onsubmit = async (e) => { e.preventDefault(); try { await onSubmit(new FormData(f), f); d.close(); } catch (err) { toast(err.message, true); } };
  d.showModal();
}
const varsHelp = () => `<div class="hint">Переменные: ${Object.entries(S.settings?.vars || { $username: "ник", $product: "товар", $order_id: "заказ" }).map(([k, v]) => `<code>${k}</code> — ${v}`).join(", ")}</div>`;
async function lotDialog(l) {
  S.settings = S.settings || await api("/api/settings").catch(() => null);
  const n = !l; l = l || { enabled: 1, name: "", match: "", per_order: 0, low_stock: 3,
    template: "Спасибо за покупку, $username! 🎉\nВаш товар:\n$product\n\nПроверьте и подтвердите заказ #$order_id 🙏" };
  dialog(`<h3>${n ? "Новый товар" : "Изменить товар"}</h3>
    <label class="f">Название (для себя)<input name="name" value="${esc(l.name)}" placeholder="Ключи Steam"></label>
    <label class="f">Часть названия лота на FunPay<input name="match" required value="${esc(l.match)}" placeholder="Например: Ключ Steam Random">
      <span class="hint">Бот сравнивает с названием заказа без учёта регистра. Если подходит несколько товаров, выбирается самое длинное совпадение.</span></label>
    <label class="f">Сообщение при выдаче<textarea name="template" rows="5" required>${esc(l.template)}</textarea>${varsHelp()}</label>
    ${n ? `<label class="f">Товар сразу на склад (по одному в строке)<textarea name="items" rows="4" class="mono" placeholder="XXXX-YYYY-ZZZZ"></textarea></label>` : ""}
    <div class="grid g2"><label class="f">Предупредить, когда останется<input name="low_stock" type="number" min="0" value="${l.low_stock}"></label><div></div></div>
    <label class="switch"><span>Всегда 1 шт. на заказ<div class="hint">Выключено — выдаёт столько, сколько купили</div></span><input type="checkbox" name="per_order" ${l.per_order ? "checked" : ""}><span class="tr"></span></label>
    <label class="switch"><span>Автовыдача включена</span><input type="checkbox" name="enabled" ${l.enabled ? "checked" : ""}><span class="tr"></span></label>
    <div class="actions"><button class="btn text" data-cancel>Отмена</button><button class="btn filled">Сохранить</button></div>`,
  async (fd) => { const body = { name: fd.get("name"), match: fd.get("match"), template: fd.get("template"), items: fd.get("items") || "",
      low_stock: +fd.get("low_stock"), per_order: fd.get("per_order") === "on", enabled: fd.get("enabled") === "on" };
    await (n ? post("/api/lots", body) : api("/api/lots/" + l.id, { method: "PUT", body })); toast("Сохранено"); loadLots(); });
}
async function stockDialog(l) {
  const items = await api(`/api/lots/${l.id}/stock`).catch(() => []);
  dialog(`<h3>Склад: ${esc(l.name)}</h3>
    <label class="f">Добавить товар (по одному в строке)<textarea name="items" rows="6" class="mono" placeholder="KEY-1\nKEY-2\nlogin:password"></textarea></label>
    <label class="switch"><span>Пропускать дубликаты</span><input type="checkbox" name="unique" checked><span class="tr"></span></label>
    <details><summary class="muted small">Сейчас на складе: ${items.length} шт. (показать / изменить всё)</summary>
      <textarea name="all" rows="8" class="mono" style="margin-top:8px">${esc(items.map((i) => i.item).join("\n"))}</textarea>
      <button class="btn sm danger" id="replace" style="margin-top:8px">Заменить склад этим списком</button></details>
    <div class="actions"><button class="btn text" data-cancel>Закрыть</button><button class="btn filled">Добавить</button></div>`,
  async (fd) => { const r = await post(`/api/lots/${l.id}/stock`, { items: fd.get("items"), unique: fd.get("unique") === "on" });
    toast(`Добавлено ${r.added} шт., всего ${r.left}`); loadLots(); });
  $("#replace").onclick = async (e) => { e.preventDefault(); if (!confirm("Заменить весь склад?")) return;
    const r = await act(() => api(`/api/lots/${l.id}/stock`, { method: "PUT", body: { items: $("#dlg-form").all.value } }));
    toast(`На складе ${r.left} шт.`); $("#dlg").close(); loadLots(); };
}

/* ------------------------------------------------------------ автоответы */
const MODES = { contains: "содержит", exact: "точно", regex: "regex" };
async function viewRules(v) {
  S.settings = await api("/api/settings"); const b = S.settings.bot;
  v.innerHTML = `<div class="stack">
    <div class="card"><h3>Шаблоны бота</h3><form id="tpl" class="stack">
      <label class="switch"><span>Приветствовать новых покупателей<div class="hint">Не чаще раза в ${b.greeting_cooldown_hours} ч на чат</div></span><input type="checkbox" name="greeting_enabled" ${b.greeting_enabled ? "checked" : ""}><span class="tr"></span></label>
      <textarea name="greeting_text" rows="2">${esc(b.greeting_text)}</textarea>
      <label class="switch"><span>Благодарить после подтверждения заказа</span><input type="checkbox" name="thanks_enabled" ${b.thanks_enabled ? "checked" : ""}><span class="tr"></span></label>
      <textarea name="thanks_text" rows="2">${esc(b.thanks_text)}</textarea>
      <label class="f">Если товар закончился<textarea name="out_of_stock_text" rows="2">${esc(b.out_of_stock_text)}</textarea></label>
      ${varsHelp()}<div class="row"><button class="btn filled">Сохранить шаблоны</button></div></form></div>
    <div class="card"><h3>Автоответы по ключевым словам <button class="btn sm filled" id="rule-add">${icon("plus")}Добавить</button></h3>
      <p class="hint" style="margin-top:-6px">Варианты триггера разделяй через <code>|</code>: <code>привет|здравствуйте</code>. Срабатывает первое подходящее правило.</p>
      <div class="list" id="rlist"></div></div></div>`;
  $("#tpl").onsubmit = (e) => { e.preventDefault(); const f = e.target;
    act(() => api("/api/settings", { method: "PUT", body: { bot: { greeting_enabled: f.greeting_enabled.checked, greeting_text: f.greeting_text.value,
      thanks_enabled: f.thanks_enabled.checked, thanks_text: f.thanks_text.value, out_of_stock_text: f.out_of_stock_text.value } } }), "Шаблоны сохранены"); };
  $("#rule-add").onclick = () => ruleDialog();
  loadRules();
}
async function loadRules() {
  const rules = await api("/api/rules").catch(() => []);
  $("#rlist").innerHTML = rules.length ? rules.map((r) => `<div class="item"><div class="grow">
      <div class="row"><b>${esc(r.trigger)}</b><span class="tag">${MODES[r.match]}</span>${r.enabled ? "" : '<span class="tag">выкл</span>'}<span class="small muted">сработало: ${r.hits}</span></div>
      <div class="small muted" style="white-space:pre-wrap">${esc(r.response)}</div></div>
      <button class="icon-btn" data-e="${r.id}">${icon("edit")}</button><button class="icon-btn" data-x="${r.id}">${icon("del")}</button></div>`).join("")
    : `<div class="empty">Правил нет</div>`;
  $("#rlist").onclick = (e) => { const b = e.target.closest("button"); if (!b) return; const r = rules.find((x) => x.id == (b.dataset.e || b.dataset.x));
    if (b.dataset.e) ruleDialog(r); if (b.dataset.x && confirm("Удалить правило?")) act(() => api("/api/rules/" + r.id, { method: "DELETE" }), "Удалено").then(loadRules); };
}
function ruleDialog(r) {
  const n = !r; r = r || { enabled: 1, trigger: "", match: "contains", response: "" };
  dialog(`<h3>${n ? "Новый автоответ" : "Изменить автоответ"}</h3>
    <label class="f">Если сообщение<select name="match">${Object.entries(MODES).map(([k, v]) => `<option value="${k}" ${r.match === k ? "selected" : ""}>${{ contains: "содержит", exact: "в точности равно", regex: "подходит под регулярное выражение" }[k]}</option>`).join("")}</select></label>
    <label class="f">Триггер<input name="trigger" required value="${esc(r.trigger)}" placeholder="!наличие|есть в наличии"></label>
    <label class="f">Ответ<textarea name="response" rows="4" required>${esc(r.response)}</textarea><span class="hint"><code>$username</code> — ник покупателя</span></label>
    <label class="switch"><span>Включено</span><input type="checkbox" name="enabled" ${r.enabled ? "checked" : ""}><span class="tr"></span></label>
    <div class="actions"><button class="btn text" data-cancel>Отмена</button><button class="btn filled">Сохранить</button></div>`,
  async (fd) => { const body = { trigger: fd.get("trigger"), match: fd.get("match"), response: fd.get("response"), enabled: fd.get("enabled") === "on" };
    await (n ? post("/api/rules", body) : api("/api/rules/" + r.id, { method: "PUT", body })); toast("Сохранено"); loadRules(); });
}

/* ------------------------------------------------------------ журнал */
async function viewLog(v) {
  v.innerHTML = `<div class="stack"><div class="chips" id="lf">${[["", "Все"], ["ok", "Успех"], ["info", "Инфо"], ["warn", "Внимание"], ["error", "Ошибки"]]
    .map(([k, n], i) => `<button class="chip ${i ? "" : "on"}" data-k="${k}">${n}</button>`).join("")}</div><div class="card" id="loglist"></div></div>`;
  let lvl = ""; const load = async () => { const evs = await api("/api/events?limit=300" + (lvl ? "&level=" + lvl : "")).catch(() => null);
    if (evs && S.route === "log") $("#loglist").innerHTML = evList(evs); };
  $("#lf").onclick = (e) => { const c = e.target.closest(".chip"); if (!c) return; lvl = c.dataset.k;
    $("#lf").querySelectorAll(".chip").forEach((x) => x.classList.toggle("on", x === c)); load(); };
  load(); S.timer = setInterval(load, 8000);
}

/* ------------------------------------------------------------ настройки */
const sw = (name, title, on, hint = "") => `<label class="switch"><span>${title}${hint ? `<div class="hint">${hint}</div>` : ""}</span><input type="checkbox" name="${name}" ${on ? "checked" : ""}><span class="tr"></span></label>`;
async function viewSettings(v) {
  const s = S.settings = await api("/api/settings"), b = s.bot, t = s.telegram;
  v.innerHTML = `<div class="grid g2" style="align-items:start">
  <form class="card stack" id="f-acc"><h3>Аккаунт FunPay</h3>
    <div class="banner" style="background:var(--surf2);color:var(--text)"><span class="small">🔐 <b>golden_key</b> даёт полный доступ к аккаунту. Он хранится только в файле <code>data/config.json</code> на этом устройстве и никуда не отправляется, кроме funpay.com.</span></div>
    <label class="f">golden_key<input name="golden_key" type="password" autocomplete="off" placeholder="${s.has_key ? "сохранён " + esc(s.key_hint) + " — введи новый, чтобы заменить" : "32 символа из cookie funpay.com"}"></label>
    <details class="small"><summary class="muted">Где взять golden_key?</summary><ol class="muted" style="padding-left:18px;margin:6px 0">
      <li>Войди на funpay.com в браузере на ПК.</li><li>Нажми F12 → вкладка <b>Application</b> (в Firefox — <b>Хранилище</b>) → Cookies → https://funpay.com.</li>
      <li>Скопируй значение <b>golden_key</b>.</li><li>User-Agent того же браузера: открой консоль (F12 → Console) и введи <code>navigator.userAgent</code>.</li></ol></details>
    <label class="f">User-Agent браузера<input name="user_agent" value="${esc(s.user_agent)}"></label>
    ${sw("demo", "Демо-режим", s.demo, "Ничего не отправляется на FunPay — для проверки панели")}
    <div class="row"><button class="btn filled">Сохранить и перезапустить</button>${s.has_key ? `<button class="btn danger" id="forget">Удалить ключ</button>` : ""}</div></form>

  <form class="card stack" id="f-bot"><h3>Работа бота</h3>
    ${sw("auto_reply", "Автоответы и приветствие", b.auto_reply)}
    ${sw("auto_delivery", "Автовыдача товара", b.auto_delivery)}
    ${sw("auto_raise", "Автоподнятие лотов", b.auto_raise, "FunPay сам ограничивает частоту — бот ждёт, сколько скажет сайт")}
    ${sw("autostart", "Запускать бота вместе с панелью", b.autostart)}
    <div class="grid g2"><label class="f">Интервал поднятия, мин<input name="raise_interval_min" type="number" min="10" value="${b.raise_interval_min}"></label>
    <label class="f">Опрос FunPay, сек<input name="poll_delay" type="number" min="4" step="1" value="${b.poll_delay}"><span class="hint">Не меньше 4, иначе можно словить ограничения</span></label>
    <label class="f">Пауза приветствия, ч<input name="greeting_cooldown_hours" type="number" min="0" value="${b.greeting_cooldown_hours}"></label></div>
    <div class="row"><button class="btn filled">Сохранить</button></div></form>

  <form class="card stack" id="f-tg"><h3>Уведомления в Telegram</h3>
    ${sw("enabled", "Включить уведомления", t.enabled)}
    <label class="f">Токен бота<input name="token" type="password" autocomplete="off" placeholder="${t.token ? "сохранён " + esc(t.token) : "123456:ABC… от @BotFather"}"></label>
    <label class="f">Твой chat_id<input name="chat_id" value="${esc(t.chat_id)}" placeholder="узнай у @userinfobot"><span class="hint">Сначала напиши своему боту /start, иначе он не сможет тебе писать.</span></label>
    ${sw("notify_orders", "Новые заказы и подтверждения", t.notify_orders)}${sw("notify_messages", "Сообщения покупателей", t.notify_messages)}
    ${sw("notify_stock", "Склад заканчивается", t.notify_stock)}${sw("notify_errors", "Ошибки и запуск бота", t.notify_errors)}
    <div class="row"><button class="btn filled">Сохранить</button><button class="btn tonal" id="tg-test">Тест</button></div></form>

  <form class="card stack" id="f-panel"><h3>Панель</h3>
    <label class="f">Доступ<select name="host"><option value="127.0.0.1" ${s.panel.host === "127.0.0.1" ? "selected" : ""}>Только с этого компьютера (безопасно)</option>
      <option value="0.0.0.0" ${s.panel.host === "0.0.0.0" ? "selected" : ""}>Из локальной сети / с телефона</option></select>
      <span class="hint">Изменения адреса и порта применятся после перезапуска программы. Для VPS лучше SSH-туннель — см. README.</span></label>
    <label class="f">Порт<input name="port" type="number" value="${s.panel.port}"></label>
    <label class="f">Новый пароль<input name="new_password" type="password" autocomplete="new-password" placeholder="оставь пустым, чтобы не менять"></label>
    <div class="row"><button class="btn filled">Сохранить</button><button class="btn" id="logout">Выйти</button></div></form></div>`;

  const put = (body, ok) => act(() => api("/api/settings", { method: "PUT", body }), ok).then((r) => { if (r.restarted) setTimeout(refreshStatus, 1500); return r; });
  $("#f-acc").onsubmit = (e) => { e.preventDefault(); const f = e.target;
    put({ golden_key: f.golden_key.value.trim() || undefined, user_agent: f.user_agent.value, demo: f.demo.checked }, "Сохранено").then(() => viewSettings(v)); };
  $("#forget")?.addEventListener("click", (e) => { e.preventDefault(); if (confirm("Удалить golden_key с этого устройства? Бот перейдёт в демо-режим."))
    act(() => post("/api/settings/forget_key"), "Ключ удалён").then(() => viewSettings(v)); });
  $("#f-bot").onsubmit = (e) => { e.preventDefault(); const f = e.target;
    put({ bot: { auto_reply: f.auto_reply.checked, auto_delivery: f.auto_delivery.checked, auto_raise: f.auto_raise.checked, autostart: f.autostart.checked,
      raise_interval_min: +f.raise_interval_min.value, poll_delay: +f.poll_delay.value, greeting_cooldown_hours: +f.greeting_cooldown_hours.value } }, "Сохранено"); };
  $("#f-tg").onsubmit = (e) => { e.preventDefault(); const f = e.target; const tg = { enabled: f.enabled.checked, chat_id: f.chat_id.value.trim(),
      notify_orders: f.notify_orders.checked, notify_messages: f.notify_messages.checked, notify_stock: f.notify_stock.checked, notify_errors: f.notify_errors.checked };
    if (f.token.value.trim()) tg.token = f.token.value.trim(); put({ telegram: tg }, "Сохранено"); };
  $("#tg-test").onclick = (e) => { e.preventDefault(); act(() => post("/api/telegram/test"), "Отправлено — проверь Telegram"); };
  $("#f-panel").onsubmit = (e) => { e.preventDefault(); const f = e.target;
    put({ panel: { host: f.host.value, port: +f.port.value, new_password: f.new_password.value || undefined } }, "Сохранено").then(() => { if (f.new_password.value) showAuth(false); }); };
  $("#logout").onclick = (e) => { e.preventDefault(); post("/api/logout").then(() => showAuth(false)); };
}

if ("serviceWorker" in navigator) navigator.serviceWorker.register("/sw.js").catch(() => {});
boot().catch((e) => { document.body.innerHTML = `<div class="empty">Панель недоступна: ${esc(e.message)}</div>`; });
