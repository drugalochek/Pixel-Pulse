"""Демо-аккаунт: позволяет пощупать панель и проверить настройки без golden_key.
Ничего не отправляет на FunPay — сообщения пишутся только в локальную базу."""
from __future__ import annotations

import itertools
import random
import time
from types import SimpleNamespace

DEMO_BUYERS = ["NightWolf", "kirill_228", "Sasha_Pro", "MegaBuyer", "lena.games", "TopDonater"]
DEMO_TEXTS = ["Привет", "Здравствуйте, товар в наличии?", "Как получить ключ?", "!помощь",
              "Спасибо, всё пришло", "а скидка есть?"]


class DemoAccount:
    demo = True

    def __init__(self):
        self.id = 1000001
        self.username = "DemoSeller"
        self._chat_ids: dict[str, int] = {}
        self._ids = itertools.count(1)
        self.sent: list[tuple] = []          # для тестов
        self.raised: list[int] = []

    def get(self, update_phpsessid: bool = False):
        return self

    def chat_for(self, name: str) -> int:
        if name not in self._chat_ids:
            self._chat_ids[name] = 5_000_000 + len(self._chat_ids) + 1
        return self._chat_ids[name]

    def get_chat_by_name(self, name: str, make_request: bool = False):
        return SimpleNamespace(id=self.chat_for(name), name=name)

    def send_message(self, chat_id, text=None, chat_name=None, **_):
        self.sent.append((chat_id, text))
        return SimpleNamespace(id=next(self._ids), text=text, chat_id=chat_id)

    def get_balance(self):
        return SimpleNamespace(total_rub=12840.5, available_rub=9310.0, total_usd=0, available_usd=0,
                               total_eur=0, available_eur=0)

    def get_chats(self, update: bool = False):
        return {}

    def get_chat_history(self, chat_id, interlocutor_username=None, **_):
        return []

    def raise_lots(self, category_id: int, *_, **__):
        self.raised.append(category_id)
        return True

    def my_categories(self) -> dict[int, str]:
        return {41: "Steam (демо)", 99: "Genshin Impact (демо)"}

    # ---- генерация событий для кнопок «Симулировать» ----
    @staticmethod
    def random_message() -> dict:
        buyer = random.choice(DEMO_BUYERS)
        return {"buyer": buyer, "text": random.choice(DEMO_TEXTS)}

    @staticmethod
    def random_order(lot_names: list[str]) -> dict:
        buyer = random.choice(DEMO_BUYERS)
        name = random.choice(lot_names) if lot_names else "Тестовый товар"
        amount = random.choice([1, 1, 1, 2])
        return {"id": "D" + str(int(time.time() * 1000))[-7:], "buyer": buyer,
                "description": f"{name}, {amount} шт." if amount > 1 else name,
                "price": round(random.uniform(49, 990), 0), "amount": amount}
