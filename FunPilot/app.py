"""FunPilot — свой бот для FunPay с веб-панелью.

Запуск:  python app.py
Панель:  http://127.0.0.1:8080
"""
from __future__ import annotations

import argparse
import logging
import os
import random
import string
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from core.bot import Bot              # noqa: E402
from core.config import DATA_DIR, Config   # noqa: E402
from core.db import DB                # noqa: E402
from core.telegram import Telegram    # noqa: E402

VERSION = "1.0.0"


def seed(db: DB, demo: bool) -> None:
    """Примеры правил при первом запуске (их можно удалить в панели)."""
    if db.one("SELECT COUNT(*) AS n FROM rules")["n"] == 0:
        db.run("INSERT INTO rules(trigger, match, response) VALUES (?,?,?)",
               ("!помощь|!help|!команды", "exact",
                "Команды:\n!наличие — что есть в наличии\n!продавец — позвать продавца"))
        db.run("INSERT INTO rules(trigger, match, response) VALUES (?,?,?)",
               ("!наличие|в наличии|есть в наличии", "contains",
                "$username, всё, что видно в лотах, — в наличии. После оплаты товар придёт сюда автоматически ⚡"))
        db.run("INSERT INTO rules(trigger, match, response) VALUES (?,?,?)",
               ("!продавец", "exact", "Позвал продавца, он ответит, как только будет на месте 🙌"))
        db.run("INSERT INTO rules(trigger, match, response) VALUES (?,?,?)",
               ("не пришло|где товар|как получить", "contains",
                "Товар выдаётся автоматически сразу после оплаты — проверьте сообщения выше. "
                "Если ничего нет, напишите !продавец"))
    if demo and db.one("SELECT COUNT(*) AS n FROM lots")["n"] == 0:
        lid = db.run("INSERT INTO lots(name, match, template, per_order, low_stock) VALUES (?,?,?,?,?)",
                     ("Ключ Steam (пример)", "Ключ Steam",
                      "Спасибо за покупку, $username! 🎉\nВаш товар:\n$product\n\n"
                      "Проверьте и подтвердите заказ #$order_id 🙏", 0, 3))

        def key():
            return "-".join("".join(random.choices(string.ascii_uppercase + string.digits, k=5)) for _ in range(3))
        db.add_stock(lid, [f"DEMO-{key()}" for _ in range(8)])


def main() -> None:
    ap = argparse.ArgumentParser(description="FunPilot — бот для FunPay с веб-панелью")
    ap.add_argument("--host", help="адрес панели (по умолчанию из настроек, обычно 127.0.0.1)")
    ap.add_argument("--port", type=int, help="порт панели (по умолчанию 8080)")
    ap.add_argument("--reset-password", action="store_true", help="сбросить пароль панели")
    ap.add_argument("--debug", action="store_true")
    args = ap.parse_args()

    logging.basicConfig(level=logging.DEBUG if args.debug else logging.INFO,
                        format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    for noisy in ("FunPayAPI", "urllib3", "uvicorn.access"):
        logging.getLogger(noisy).setLevel(logging.WARNING)

    config = Config()
    if args.reset_password:
        config.update({"panel": {"password_hash": ""}})
        print("Пароль панели сброшен — задай новый при входе.")
    db = DB(os.path.join(DATA_DIR, "funpilot.db"))
    seed(db, config.demo)
    telegram = Telegram(config)
    bot = Bot(config, db, telegram)

    from web.server import create_app
    import uvicorn

    app = create_app(config, db, bot, telegram)
    if config.get("bot", "autostart"):
        bot.start()

    host = args.host or config.get("panel", "host")
    port = args.port or config.get("panel", "port")
    shown = "127.0.0.1" if host in ("0.0.0.0", "::") else host
    print(f"\n  FunPilot {VERSION}  →  панель: http://{shown}:{port}"
          + ("   (ДЕМО-режим: укажи golden_key в настройках)" if config.demo else "") + "\n")
    try:
        uvicorn.run(app, host=host, port=port, log_level="warning")
    finally:
        bot.stop(wait=False)


if __name__ == "__main__":
    main()
