"""Ядро бота: держит онлайн, отвечает, выдаёт товар, поднимает лоты."""
from __future__ import annotations

import logging
import threading
import time
import traceback

from . import logic
from .demo import DemoAccount

log = logging.getLogger("funpilot.bot")

MAX_MSG = 1900   # FunPay режет очень длинные сообщения — делим на части


def split_text(text: str, limit: int = MAX_MSG) -> list[str]:
    text = text or ""
    if len(text) <= limit:
        return [text]
    parts, cur = [], ""
    for line in text.split("\n"):
        while len(line) > limit:
            if cur:
                parts.append(cur)
                cur = ""
            parts.append(line[:limit])
            line = line[limit:]
        if len(cur) + len(line) + 1 > limit:
            parts.append(cur)
            cur = line
        else:
            cur = f"{cur}\n{line}" if cur else line
    if cur:
        parts.append(cur)
    return parts


class Bot:
    def __init__(self, config, db, telegram):
        self.config = config
        self.db = db
        self.tg = telegram
        self.acc = None
        self.runner = None
        self.state = "stopped"          # stopped | starting | online | reconnecting | error
        self.error: str | None = None
        self.started_at: float | None = None
        self.last_poll: float | None = None
        self.balance: dict | None = None
        self.categories: dict[int, str] = {}
        self.next_raise: dict[int, float] = {}
        self.api_lock = threading.RLock()
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._t_session = self._t_balance = self._t_cats = 0.0

    # ------------------------------------------------------------------ управление
    @property
    def demo(self) -> bool:
        return self.config.demo

    def start(self) -> None:
        if self._thread and self._thread.is_alive():
            return
        self._stop.clear()
        self._thread = threading.Thread(target=self._run, name="funpilot-bot", daemon=True)
        self._thread.start()

    def stop(self, wait: bool = True) -> None:
        self._stop.set()
        if wait and self._thread and self._thread is not threading.current_thread():
            self._thread.join(timeout=15)
        self.state = "stopped"
        self.acc = self.runner = None

    def restart(self) -> None:
        self.stop()
        self.start()

    def status(self) -> dict:
        return {
            "state": self.state, "error": self.error, "demo": self.demo,
            "username": getattr(self.acc, "username", None), "user_id": getattr(self.acc, "id", None),
            "started_at": self.started_at, "last_poll": self.last_poll, "balance": self.balance,
            "categories": [{"id": k, "name": v, "next_raise": self.next_raise.get(k)}
                           for k, v in self.categories.items()],
        }

    # ------------------------------------------------------------------ главный цикл
    def _connect(self):
        if self.demo:
            return DemoAccount(), None
        from FunPayAPI import Account, Runner   # импорт тут: демо работает и без библиотеки
        key = self.config.get("golden_key")
        ua = self.config.get("user_agent") or None
        acc = Account(key, ua).get()
        return acc, Runner(acc)

    def _run(self) -> None:
        self.state, self.error = "starting", None
        fails = 0
        while not self._stop.is_set():
            try:
                self.acc, self.runner = self._connect()
                break
            except Exception as e:  # noqa: BLE001
                name = type(e).__name__
                if name == "UnauthorizedError":
                    self._fatal("golden_key недействителен или устарел — обнови его в настройках")
                    return
                fails += 1
                self.state, self.error = "reconnecting", f"Не удалось подключиться: {e}"
                self.db.log("warn", "connect", self.error)
                self._stop.wait(min(120, 10 * fails))
        if self._stop.is_set():
            return

        self.state, self.error = "online", None
        self.started_at = time.time()
        self._t_session = self._t_balance = self._t_cats = time.time()
        who = f"{self.acc.username} (id {self.acc.id})"
        self.db.log("ok", "bot", f"Бот запущен: {who}" + (" — ДЕМО-РЕЖИМ" if self.demo else ""))
        self.tg.notify("errors", f"✅ FunPilot запущен: {who}")
        self._refresh_balance()
        self._refresh_categories()

        fails = 0
        while not self._stop.is_set():
            delay = max(3.0, float(self.config.get("bot", "poll_delay", 6)))
            try:
                self._periodic()
                if self.runner is not None:
                    with self.api_lock:
                        updates = self.runner.get_updates()
                        events = self.runner.parse_updates(updates)
                    for ev in events:
                        self._dispatch(ev)
                self.last_poll = time.time()
                if fails:
                    self.db.log("ok", "connect", "Связь с FunPay восстановлена")
                fails = 0
                self.state, self.error = "online", None
            except Exception as e:  # noqa: BLE001
                if type(e).__name__ == "UnauthorizedError":
                    self._fatal("Сессия слетела: golden_key больше не действует")
                    return
                fails += 1
                self.state, self.error = "reconnecting", f"{type(e).__name__}: {e}"
                log.debug(traceback.format_exc())
                if fails in (1, 5) or fails % 30 == 0:
                    self.db.log("warn", "connect", f"Ошибка запроса к FunPay ({fails} подряд): {e}")
                if fails == 5:
                    self.tg.notify("errors", f"⚠️ FunPilot: проблемы со связью с FunPay: {e}")
                delay = min(120, delay * min(fails, 10))
            self._stop.wait(delay)

    def _fatal(self, text: str) -> None:
        self.state, self.error = "error", text
        self.db.log("error", "bot", text)
        self.tg.notify("errors", f"⛔ FunPilot остановлен: {text}")

    def _periodic(self) -> None:
        now = time.time()
        b = self.config.get("bot")
        if not self.demo and now - self._t_session > b.get("session_refresh_min", 40) * 60:
            with self.api_lock:
                self.acc.get(update_phpsessid=True)
            self._t_session = now
        if now - self._t_balance > 600:
            self._refresh_balance()
        if now - self._t_cats > 1800:
            self._refresh_categories()
        if b.get("auto_raise"):
            self._raise_tick(now)

    # ------------------------------------------------------------------ события FunPay
    def _dispatch(self, ev) -> None:
        from FunPayAPI.common.enums import EventTypes, MessageTypes
        t = ev.type
        try:
            if t is EventTypes.INITIAL_CHAT:
                # существующие диалоги не приветствуем повторно сразу после запуска
                self.db.run("INSERT OR IGNORE INTO greeted(chat_id, ts) VALUES (?,?)",
                            (str(ev.chat.id), time.time()))
            elif t is EventTypes.NEW_MESSAGE:
                m = ev.message
                system = m.author_id == 0 or (m.type not in (None, MessageTypes.NON_SYSTEM))
                self.on_message(m.chat_id, m.chat_name, m.author, m.text or m.image_link or "",
                                mine=m.author_id == self.acc.id, by_bot=bool(m.by_bot), system=system)
            elif t is EventTypes.INITIAL_ORDER:
                self._save_order(self._order_dict(ev.order), deliver_flag=0, ignore=True)
            elif t is EventTypes.NEW_ORDER:
                self.on_new_order(self._order_dict(ev.order))
            elif t is EventTypes.ORDER_STATUS_CHANGED:
                o = ev.order
                self.on_order_status(o.id, o.status.name.lower(), o.buyer_username)
        except Exception as e:  # noqa: BLE001
            self.db.log("error", "event", f"Ошибка обработки события {t}: {e}")
            log.error(traceback.format_exc())

    @staticmethod
    def _order_dict(o) -> dict:
        return {"id": o.id, "description": o.description, "price": o.price, "amount": o.amount or 1,
                "buyer": o.buyer_username, "buyer_id": o.buyer_id,
                "status": o.status.name.lower() if o.status else "paid",
                "created_at": o.date.timestamp() if getattr(o, "date", None) else None}

    # ------------------------------------------------------------------ сообщения
    def send(self, chat_id, text: str, chat_name: str | None = None, by_bot: bool = True) -> bool:
        if not text or self.acc is None:
            return False
        try:
            for part in split_text(text):
                with self.api_lock:
                    self.acc.send_message(chat_id, part, chat_name)
                self.db.run("INSERT INTO messages(chat_id, chat_name, author, mine, by_bot, text, ts) "
                            "VALUES (?,?,?,?,?,?,?)",
                            (str(chat_id), chat_name, self.acc.username, 1, int(by_bot), part, time.time()))
            return True
        except Exception as e:  # noqa: BLE001
            self.db.log("error", "send", f"Не удалось отправить сообщение в чат {chat_name or chat_id}: {e}")
            return False

    def on_message(self, chat_id, chat_name, author, text, mine=False, by_bot=False, system=False) -> None:
        if not (mine and by_bot):   # свои сообщения бота уже записаны в send()
            self.db.run("INSERT INTO messages(chat_id, chat_name, author, mine, by_bot, text, ts) "
                        "VALUES (?,?,?,?,?,?,?)",
                        (str(chat_id), chat_name, author, int(mine), int(by_bot), text, time.time()))
        if mine:
            # продавец ответил сам — не здороваемся в этом чате
            self.db.run("INSERT OR REPLACE INTO greeted(chat_id, ts) VALUES (?,?)", (str(chat_id), time.time()))
            return
        if system:
            return
        self.tg.notify("messages", f"💬 {author or chat_name}: {text[:500]}")
        b = self.config.get("bot")
        if not b.get("auto_reply"):
            return
        name = chat_name or author
        if b.get("greeting_enabled"):
            row = self.db.one("SELECT ts FROM greeted WHERE chat_id=?", (str(chat_id),))
            if logic.greeting_due(row["ts"] if row else None, b.get("greeting_cooldown_hours", 24)):
                self.send(chat_id, logic.render(b.get("greeting_text", ""), username=name), name)
                self.db.run("INSERT OR REPLACE INTO greeted(chat_id, ts) VALUES (?,?)", (str(chat_id), time.time()))
        rules = self.db.q("SELECT * FROM rules WHERE enabled=1 ORDER BY id")
        rule = logic.find_rule(rules, text)
        if rule:
            if self.send(chat_id, logic.render(rule["response"], username=name), name):
                self.db.run("UPDATE rules SET hits = hits + 1 WHERE id=?", (rule["id"],))

    # ------------------------------------------------------------------ заказы и автовыдача
    def _save_order(self, o: dict, deliver_flag: int = 0, ignore: bool = False) -> None:
        verb = "INSERT OR IGNORE" if ignore else "INSERT OR REPLACE"
        self.db.run(f"{verb} INTO orders(id, description, price, amount, buyer, buyer_id, status, created_at, delivered) "
                    "VALUES (?,?,?,?,?,?,?,?,?)",
                    (o["id"], o["description"], o.get("price") or 0, o.get("amount") or 1, o.get("buyer"),
                     o.get("buyer_id"), o.get("status") or "paid", o.get("created_at") or time.time(), deliver_flag))

    def on_new_order(self, o: dict) -> None:
        existing = self.db.one("SELECT delivered FROM orders WHERE id=?", (o["id"],))
        if existing and existing["delivered"] == 1:
            return                                   # уже выдан — защита от повторной выдачи
        if not existing:
            self._save_order(o)
        self.db.log("info", "order", f"Новый заказ #{o['id']} от {o['buyer']}: {o['description']} — {o['price']} ₽")
        self.tg.notify("orders", f"🛒 Заказ #{o['id']}\n{o['description']}\n💰 {o['price']} ₽ · 👤 {o['buyer']}")
        if self.config.get("bot", "auto_delivery"):
            self.deliver(o["id"])

    def deliver(self, order_id: str, manual: bool = False) -> tuple[bool, str]:
        o = self.db.one("SELECT * FROM orders WHERE id=?", (order_id,))
        if not o:
            return False, "Заказ не найден"
        if o["delivered"] == 1:
            return False, "Заказ уже выдан"
        if self.acc is None:
            return False, "Бот не подключён"
        lots = self.db.q("SELECT * FROM lots WHERE enabled=1")
        lot = logic.find_lot(lots, o["description"] or "")
        if not lot:
            msg = f"Для заказа #{order_id} нет правила автовыдачи — выдай вручную"
            self.db.log("info", "delivery", msg)
            return False, msg
        amount = 1 if lot["per_order"] else max(1, int(o["amount"] or 1))
        buyer = o["buyer"]
        try:
            with self.api_lock:
                chat = self.acc.get_chat_by_name(buyer, True)
        except Exception as e:  # noqa: BLE001
            chat, err = None, e
        else:
            err = None
        if not chat:
            self.db.run("UPDATE orders SET delivered=-1, lot_id=? WHERE id=?", (lot["id"], order_id))
            msg = f"Не нашёл чат с {buyer} для заказа #{order_id}" + (f": {err}" if err else "")
            self.db.log("error", "delivery", msg)
            self.tg.notify("errors", "⛔ " + msg)
            return False, msg

        items = self.db.take_stock(lot["id"], amount)
        values = dict(username=buyer, order_id=order_id, lot=lot["name"], amount=amount, price=o["price"])
        if items is None:
            self.db.run("UPDATE orders SET delivered=-1, lot_id=? WHERE id=?", (lot["id"], order_id))
            if not manual:
                self.send(chat.id, logic.render(self.config.get("bot", "out_of_stock_text"), **values), buyer)
            msg = f"Склад «{lot['name']}» пуст: заказ #{order_id} ({amount} шт.) не выдан"
            self.db.log("warn", "delivery", msg)
            self.tg.notify("stock", "📦 " + msg)
            return False, msg

        text = logic.render(lot["template"], product="\n".join(items), **values)
        if not self.send(chat.id, text, buyer):
            self.db.return_stock(lot["id"], items)
            self.db.run("UPDATE orders SET delivered=-1, lot_id=? WHERE id=?", (lot["id"], order_id))
            return False, f"Ошибка отправки — товар вернул на склад (заказ #{order_id})"

        self.db.run("UPDATE orders SET delivered=1, delivered_items=?, lot_id=? WHERE id=?",
                    ("\n".join(items), lot["id"], order_id))
        self.db.run("UPDATE lots SET delivered = delivered + ? WHERE id=?", (amount, lot["id"]))
        self.db.log("ok", "delivery", f"Выдан заказ #{order_id} ({lot['name']} × {amount}) → {buyer}")
        left = self.db.stock_count(lot["id"])
        if left <= lot["low_stock"]:
            msg = f"На складе «{lot['name']}» осталось {left} шт."
            self.db.log("warn", "stock", msg)
            self.tg.notify("stock", "📦 " + msg)
        return True, "Выдано"

    def on_order_status(self, order_id: str, status: str, buyer: str | None = None) -> None:
        o = self.db.one("SELECT status, buyer FROM orders WHERE id=?", (order_id,))
        if not o:
            return
        self.db.run("UPDATE orders SET status=? WHERE id=?", (status, order_id))
        if o["status"] == status:
            return
        icon = {"closed": "✅", "refunded": "↩️"}.get(status, "🔄")
        text = {"closed": "подтверждён покупателем", "refunded": "возвращён"}.get(status, status)
        self.db.log("ok" if status == "closed" else "warn", "order", f"Заказ #{order_id} {text}")
        self.tg.notify("orders", f"{icon} Заказ #{order_id} {text}")
        if status == "closed" and self.config.get("bot", "thanks_enabled") and self.acc is not None:
            name = buyer or o["buyer"]
            try:
                with self.api_lock:
                    chat = self.acc.get_chat_by_name(name, True)
                if chat:
                    self.send(chat.id, logic.render(self.config.get("bot", "thanks_text"),
                                                    username=name, order_id=order_id), name)
            except Exception as e:  # noqa: BLE001
                self.db.log("warn", "send", f"Не отправил благодарность {name}: {e}")

    # ------------------------------------------------------------------ баланс и поднятие
    def _refresh_balance(self) -> None:
        self._t_balance = time.time()
        try:
            with self.api_lock:
                b = self.acc.get_balance()
            self.balance = {"rub": b.total_rub, "rub_available": b.available_rub,
                            "usd": b.total_usd, "eur": b.total_eur}
        except Exception as e:  # noqa: BLE001
            log.debug("balance: %s", e)

    def _refresh_categories(self) -> None:
        self._t_cats = time.time()
        try:
            if isinstance(self.acc, DemoAccount):
                cats = self.acc.my_categories()
            else:
                from FunPayAPI.common.enums import SubCategoryTypes
                with self.api_lock:
                    lots = self.acc.get_user(self.acc.id).get_lots()
                cats = {l.subcategory.category.id: l.subcategory.category.name
                        for l in lots if l.subcategory and l.subcategory.type is SubCategoryTypes.COMMON}
            self.categories = cats
        except Exception as e:  # noqa: BLE001
            self.db.log("warn", "raise", f"Не удалось получить список лотов: {e}")

    def _raise_tick(self, now: float) -> None:
        interval = max(10, int(self.config.get("bot", "raise_interval_min", 60))) * 60
        for cid, name in list(self.categories.items()):
            if now < self.next_raise.get(cid, 0):
                continue
            try:
                with self.api_lock:
                    self.acc.raise_lots(cid)
                self.next_raise[cid] = now + interval
                self.db.log("ok", "raise", f"Лоты подняты: {name}")
            except Exception as e:  # noqa: BLE001
                wait = getattr(e, "wait_time", None)
                if wait:
                    self.next_raise[cid] = now + wait + 15
                else:
                    self.next_raise[cid] = now + 600
                    self.db.log("warn", "raise", f"Не удалось поднять «{name}»: {e}")

    def raise_now(self) -> None:
        self.next_raise.clear()

    # ------------------------------------------------------------------ чаты для панели
    def chats(self) -> list[dict]:
        rows = self.db.q("""SELECT m.chat_id, m.chat_name, m.text, m.ts, m.mine FROM messages m
                            JOIN (SELECT chat_id, MAX(id) AS mid FROM messages GROUP BY chat_id) x
                            ON m.id = x.mid ORDER BY m.ts DESC LIMIT 200""")
        result = {r["chat_id"]: {"id": r["chat_id"], "name": r["chat_name"], "last": r["text"],
                                 "ts": r["ts"], "mine": bool(r["mine"]), "unread": False} for r in rows}
        if self.acc is not None and not isinstance(self.acc, DemoAccount):
            try:
                with self.api_lock:
                    live = self.acc.get_chats(update=True)
                for c in live.values():
                    item = result.setdefault(str(c.id), {"id": str(c.id), "name": c.name, "ts": 0, "mine": False})
                    item["name"] = c.name or item["name"]
                    item["last"] = c.last_message_text
                    item["unread"] = bool(c.unread)
            except Exception as e:  # noqa: BLE001
                log.debug("chats: %s", e)
        return list(result.values())

    def history(self, chat_id: str, name: str | None = None) -> list[dict]:
        if self.acc is not None and not isinstance(self.acc, DemoAccount):
            try:
                cid = int(chat_id) if str(chat_id).isdigit() else chat_id
                with self.api_lock:
                    msgs = self.acc.get_chat_history(cid, interlocutor_username=name)
                return [{"author": m.author, "text": m.text or m.image_link or "", "mine": m.author_id == self.acc.id,
                         "by_bot": bool(m.by_bot) or (m.text or "").startswith(self.acc.bot_character),
                         "system": m.author_id == 0, "ts": None} for m in msgs]
            except Exception as e:  # noqa: BLE001
                log.debug("history: %s", e)
        rows = self.db.q("SELECT * FROM messages WHERE chat_id=? ORDER BY id DESC LIMIT 200", (str(chat_id),))
        return [{"author": r["author"], "text": r["text"], "mine": bool(r["mine"]), "by_bot": bool(r["by_bot"]),
                 "system": False, "ts": r["ts"]} for r in reversed(rows)]

    # ------------------------------------------------------------------ демо
    def simulate_message(self, buyer: str | None = None, text: str | None = None) -> dict:
        if not isinstance(self.acc, DemoAccount):
            raise RuntimeError("Только в демо-режиме")
        m = DemoAccount.random_message()
        buyer, text = buyer or m["buyer"], text or m["text"]
        self.on_message(self.acc.chat_for(buyer), buyer, buyer, text)
        return {"buyer": buyer, "text": text}

    def simulate_order(self) -> dict:
        if not isinstance(self.acc, DemoAccount):
            raise RuntimeError("Только в демо-режиме")
        lots = [l["match"] for l in self.db.q("SELECT match FROM lots WHERE enabled=1")]
        o = DemoAccount.random_order(lots)
        o.update(status="paid", buyer_id=0)
        self.on_new_order(o)
        return o
