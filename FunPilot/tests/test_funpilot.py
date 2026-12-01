"""Тесты логики FunPilot (без сети). Запуск: python -m unittest discover tests"""
import os
import sys
import tempfile
import time
import unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from core import logic                      # noqa: E402
from core.bot import Bot, split_text        # noqa: E402
from core.config import Config              # noqa: E402
from core.db import DB                      # noqa: E402
from core.demo import DemoAccount           # noqa: E402


class FakeTG:
    def __init__(self):
        self.sent = []

    def notify(self, kind, text):
        self.sent.append((kind, text))

    def send_now(self, text):
        return True, "ok"


def make_bot():
    tmp = tempfile.mkdtemp()
    cfg = Config(os.path.join(tmp, "config.json"))
    db = DB(os.path.join(tmp, "t.db"))
    bot = Bot(cfg, db, FakeTG())
    bot.acc = DemoAccount()
    return bot, cfg, db


class LogicTests(unittest.TestCase):
    def test_render(self):
        self.assertEqual(logic.render("Привет, $username! #$order_id", username="Vasya", order_id="AB12"),
                         "Привет, Vasya! #AB12")

    def test_rule_modes(self):
        self.assertTrue(logic.rule_matches({"trigger": "привет|здравствуйте", "match": "contains"}, "Ну ПРИВЕТ"))
        self.assertFalse(logic.rule_matches({"trigger": "!помощь", "match": "exact"}, "!помощь пожалуйста"))
        self.assertTrue(logic.rule_matches({"trigger": "!помощь|!help", "match": "exact"}, "  !HELP "))
        self.assertTrue(logic.rule_matches({"trigger": r"\bскидк", "match": "regex"}, "а скидка есть?"))
        self.assertFalse(logic.rule_matches({"trigger": "([", "match": "regex"}, "что угодно"))
        self.assertFalse(logic.rule_matches({"trigger": "привет", "match": "contains", "enabled": 0}, "привет"))
        self.assertTrue(logic.rule_matches({"trigger": "ещё", "match": "contains"}, "есть еще?"))

    def test_find_lot_longest(self):
        lots = [{"id": 1, "match": "Steam", "enabled": 1}, {"id": 2, "match": "Ключ Steam Random", "enabled": 1}]
        self.assertEqual(logic.find_lot(lots, "Ключ Steam Random, 2 шт.")["id"], 2)
        self.assertEqual(logic.find_lot(lots, "Аккаунт Steam")["id"], 1)
        self.assertIsNone(logic.find_lot(lots, "Genshin"))

    def test_greeting_due(self):
        now = time.time()
        self.assertTrue(logic.greeting_due(None, 24, now))
        self.assertFalse(logic.greeting_due(now - 3600, 24, now))
        self.assertTrue(logic.greeting_due(now - 25 * 3600, 24, now))

    def test_split(self):
        parts = split_text("a" * 5000)
        self.assertTrue(all(len(p) <= 1900 for p in parts))
        self.assertEqual("".join(parts), "a" * 5000)
        self.assertEqual(split_text("коротко"), ["коротко"])


class StockTests(unittest.TestCase):
    def test_take_and_return(self):
        _, _, db = make_bot()
        lid = db.run("INSERT INTO lots(name, match, template) VALUES ('x','x','$product')")
        self.assertEqual(db.add_stock(lid, ["A", " B ", "", "C"]), 3)
        self.assertIsNone(db.take_stock(lid, 5))
        self.assertEqual(db.stock_count(lid), 3)
        got = db.take_stock(lid, 2)
        self.assertEqual(got, ["A", "B"])
        db.return_stock(lid, got)
        self.assertEqual(db.take_stock(lid, 3), ["A", "B", "C"])


class BotFlowTests(unittest.TestCase):
    def setUp(self):
        self.bot, self.cfg, self.db = make_bot()
        self.lid = self.db.run("INSERT INTO lots(name, match, template, low_stock) VALUES (?,?,?,?)",
                               ("Ключи", "Ключ Steam", "Держи, $username:\n$product\nЗаказ #$order_id", 1))
        self.db.add_stock(self.lid, ["K1", "K2", "K3"])
        self.db.run("INSERT INTO rules(trigger, match, response) VALUES ('!наличие','exact','Есть, $username')")

    def order(self, oid, amount=1, desc="Ключ Steam Random"):
        return {"id": oid, "description": desc, "price": 100, "amount": amount, "buyer": "Petya", "buyer_id": 7}

    def test_autodelivery(self):
        self.bot.on_new_order(self.order("A1", 2))
        row = self.db.one("SELECT * FROM orders WHERE id='A1'")
        self.assertEqual(row["delivered"], 1)
        self.assertEqual(row["delivered_items"], "K1\nK2")
        self.assertIn("K1\nK2", self.bot.acc.sent[-1][1])
        self.assertIn("Заказ #A1", self.bot.acc.sent[-1][1])
        self.assertEqual(self.db.stock_count(self.lid), 1)
        # мало товара -> предупреждение
        self.assertTrue(any(k == "stock" for k, _ in self.bot.tg.sent))

    def test_no_double_delivery(self):
        self.bot.on_new_order(self.order("A2"))
        n = len(self.bot.acc.sent)
        self.bot.on_new_order(self.order("A2"))
        self.assertEqual(len(self.bot.acc.sent), n)
        self.assertEqual(self.db.stock_count(self.lid), 2)

    def test_out_of_stock_and_manual(self):
        self.bot.on_new_order(self.order("A3", 5))
        self.assertEqual(self.db.one("SELECT delivered FROM orders WHERE id='A3'")["delivered"], -1)
        self.assertIn("закончился", self.bot.acc.sent[-1][1])
        self.assertEqual(self.db.stock_count(self.lid), 3)       # ничего не списано
        self.db.add_stock(self.lid, ["K4", "K5"])
        ok, _ = self.bot.deliver("A3", manual=True)
        self.assertTrue(ok)
        self.assertEqual(self.db.stock_count(self.lid), 0)

    def test_send_failure_returns_stock(self):
        def boom(*a, **k):
            raise RuntimeError("network")
        self.bot.acc.send_message = boom
        self.bot.on_new_order(self.order("A4"))
        self.assertEqual(self.db.stock_count(self.lid), 3)
        self.assertEqual(self.db.one("SELECT delivered FROM orders WHERE id='A4'")["delivered"], -1)

    def test_unknown_lot_not_touched(self):
        self.bot.on_new_order(self.order("A5", desc="Голда WoW"))
        self.assertEqual(self.db.one("SELECT delivered FROM orders WHERE id='A5'")["delivered"], 0)
        self.assertEqual(self.bot.acc.sent, [])

    def test_greeting_and_rule(self):
        cid = self.bot.acc.chat_for("Masha")
        self.bot.on_message(cid, "Masha", "Masha", "!наличие")
        texts = [t for _, t in self.bot.acc.sent]
        self.assertEqual(len(texts), 2)                       # приветствие + ответ
        self.assertIn("Masha", texts[0])
        self.assertEqual(texts[1], "Есть, Masha")
        self.bot.on_message(cid, "Masha", "Masha", "!наличие")
        self.assertEqual(len(self.bot.acc.sent), 3)           # второй раз без приветствия
        self.assertEqual(self.db.one("SELECT hits FROM rules")["hits"], 2)

    def test_ignore_own_and_system(self):
        cid = self.bot.acc.chat_for("Masha")
        self.bot.on_message(cid, "Masha", "DemoSeller", "!наличие", mine=True)
        self.bot.on_message(cid, "Masha", "FunPay", "Покупатель оплатил заказ", system=True)
        self.assertEqual(self.bot.acc.sent, [])

    def test_thanks_on_close(self):
        self.bot.on_new_order(self.order("A6"))
        self.bot.on_order_status("A6", "closed")
        self.assertIn("Спасибо", self.bot.acc.sent[-1][1])
        self.assertEqual(self.db.one("SELECT status FROM orders WHERE id='A6'")["status"], "closed")
        n = len(self.bot.acc.sent)
        self.bot.on_order_status("A6", "closed")               # повтор — без второго спасибо
        self.assertEqual(len(self.bot.acc.sent), n)

    def test_raise_wait_time(self):
        class RaiseErr(Exception):
            wait_time = 1800
        self.bot.categories = {41: "Steam"}
        now = time.time()
        self.bot._raise_tick(now)
        self.assertEqual(self.bot.acc.raised, [41])
        self.bot._raise_tick(now + 5)                          # рано — не поднимаем
        self.assertEqual(self.bot.acc.raised, [41])

        def wait(*_):
            raise RaiseErr()
        self.bot.acc.raise_lots = wait
        self.bot.next_raise.clear()
        self.bot._raise_tick(now)
        self.assertAlmostEqual(self.bot.next_raise[41], now + 1815, delta=1)


class ApiTests(unittest.TestCase):
    def test_auth_and_crud(self):
        try:
            from fastapi.testclient import TestClient
        except Exception:  # noqa: BLE001
            self.skipTest("нет httpx")
        from web.server import create_app
        bot, cfg, db = make_bot()
        bot.stop = bot.start = bot.restart = lambda *a, **k: None
        c = TestClient(create_app(cfg, db, bot, FakeTG()))
        self.assertEqual(c.get("/api/status").status_code, 401)
        self.assertTrue(c.get("/api/auth").json()["setup"])
        self.assertEqual(c.post("/api/setup", json={"password": "123"}).status_code, 400)
        self.assertEqual(c.post("/api/setup", json={"password": "secret123"}).status_code, 200)
        self.assertEqual(c.get("/api/status").status_code, 200)
        lot = c.post("/api/lots", json={"name": "Ключи", "match": "Ключ", "template": "$product", "items": "A\nB\nA"}).json()
        r = c.post(f"/api/lots/{lot['id']}/stock", json={"items": "B\nC\nC", "unique": True}).json()
        self.assertEqual(r, {"added": 1, "left": 4})
        self.assertEqual(c.post("/api/rules", json={"trigger": "", "response": "x"}).status_code, 400)
        self.assertEqual(c.post("/api/rules", json={"trigger": "hi", "response": "yo"}).status_code, 200)
        s = c.get("/api/settings").json()
        self.assertTrue(s["demo"])
        self.assertEqual(c.put("/api/settings", json={"golden_key": "bad key!"}).status_code, 400)
        c.put("/api/settings", json={"golden_key": "a" * 32})
        self.assertEqual(c.get("/api/settings").json()["key_hint"], "••••aaaa")
        self.assertFalse(cfg.demo)
        # выход и неправильный пароль
        c.post("/api/logout")
        c.cookies.clear()
        self.assertEqual(c.post("/api/login", json={"password": "wrong"}).status_code, 401)
        self.assertEqual(c.post("/api/login", json={"password": "secret123"}).status_code, 200)
        self.assertEqual(c.get("/").status_code, 200)


if __name__ == "__main__":
    unittest.main()
