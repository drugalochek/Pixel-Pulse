"""Веб-панель FunPilot (FastAPI). Открывается в браузере на ПК и телефоне."""
from __future__ import annotations

import hashlib
import hmac
import os
import secrets
import time
from datetime import datetime, timedelta

from fastapi import Body, Depends, FastAPI, HTTPException, Request, Response
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles

from core.logic import VARS_HELP

STATIC = os.path.join(os.path.dirname(os.path.abspath(__file__)), "static")
COOKIE = "fp_session"
SESSION_DAYS = 30


# ---------------------------------------------------------------- пароль и сессия
def hash_password(password: str, salt: str | None = None, iters: int = 200_000) -> str:
    salt = salt or secrets.token_hex(16)
    h = hashlib.pbkdf2_hmac("sha256", password.encode(), salt.encode(), iters).hex()
    return f"pbkdf2${iters}${salt}${h}"


def check_password(password: str, stored: str) -> bool:
    try:
        _, iters, salt, h = stored.split("$")
        return hmac.compare_digest(hash_password(password, salt, int(iters)).split("$")[3], h)
    except Exception:  # noqa: BLE001
        return False


def make_token(secret: str, pw_hash: str) -> str:
    exp = str(int(time.time()) + SESSION_DAYS * 86400)
    sig = hmac.new(secret.encode(), f"{exp}|{pw_hash}".encode(), hashlib.sha256).hexdigest()
    return f"{exp}.{sig}"


def token_ok(token: str | None, secret: str, pw_hash: str) -> bool:
    if not token or "." not in token or not pw_hash:
        return False
    exp, sig = token.split(".", 1)
    good = hmac.new(secret.encode(), f"{exp}|{pw_hash}".encode(), hashlib.sha256).hexdigest()
    return hmac.compare_digest(sig, good) and exp.isdigit() and int(exp) > time.time()


def create_app(config, db, bot, telegram) -> FastAPI:
    app = FastAPI(title="FunPilot", docs_url=None, redoc_url=None, openapi_url=None)
    fails: dict[str, list[float]] = {}

    def auth(request: Request):
        p = config.get("panel")
        if not token_ok(request.cookies.get(COOKIE), p["secret"], p["password_hash"]):
            raise HTTPException(401, "Нужно войти")

    def set_session(resp: Response, request: Request):
        p = config.get("panel")
        resp.set_cookie(COOKIE, make_token(p["secret"], p["password_hash"]), max_age=SESSION_DAYS * 86400,
                        httponly=True, samesite="strict", secure=request.url.scheme == "https")

    # ------------------------------------------------------------ вход
    @app.get("/api/auth")
    def auth_state(request: Request):
        p = config.get("panel")
        return {"setup": not p["password_hash"],
                "logged": token_ok(request.cookies.get(COOKIE), p["secret"], p["password_hash"])}

    @app.post("/api/setup")
    def setup(request: Request, response: Response, data: dict = Body(...)):
        if config.get("panel", "password_hash"):
            raise HTTPException(400, "Пароль уже задан")
        pw = str(data.get("password") or "")
        if len(pw) < 6:
            raise HTTPException(400, "Пароль минимум 6 символов")
        config.update({"panel": {"password_hash": hash_password(pw)}})
        set_session(response, request)
        return {"ok": True}

    @app.post("/api/login")
    def login(request: Request, response: Response, data: dict = Body(...)):
        ip = request.client.host if request.client else "?"
        recent = [t for t in fails.get(ip, []) if t > time.time() - 600]
        if len(recent) >= 10:
            raise HTTPException(429, "Слишком много попыток, подожди 10 минут")
        if not check_password(str(data.get("password") or ""), config.get("panel", "password_hash")):
            fails[ip] = recent + [time.time()]
            raise HTTPException(401, "Неверный пароль")
        fails.pop(ip, None)
        set_session(response, request)
        return {"ok": True}

    @app.post("/api/logout")
    def logout(response: Response):
        response.delete_cookie(COOKIE)
        return {"ok": True}

    # ------------------------------------------------------------ сводка
    @app.get("/api/status", dependencies=[Depends(auth)])
    def status():
        now = datetime.now()
        midnight = datetime(now.year, now.month, now.day).timestamp()

        def agg(since: float) -> dict:
            r = db.one("SELECT COUNT(*) AS n, COALESCE(SUM(price),0) AS s FROM orders "
                       "WHERE created_at>=? AND status!='refunded'", (since,))
            return {"count": r["n"], "sum": round(r["s"], 2)}

        days = []
        for i in range(13, -1, -1):
            d = datetime(now.year, now.month, now.day) - timedelta(days=i)
            a, b = d.timestamp(), (d + timedelta(days=1)).timestamp()
            r = db.one("SELECT COUNT(*) AS n, COALESCE(SUM(price),0) AS s FROM orders "
                       "WHERE created_at>=? AND created_at<? AND status!='refunded'", (a, b))
            days.append({"date": d.strftime("%d.%m"), "count": r["n"], "sum": round(r["s"], 2)})
        lots = db.q("SELECT l.id, l.name, l.low_stock, (SELECT COUNT(*) FROM stock s WHERE s.lot_id=l.id) AS left "
                    "FROM lots l WHERE l.enabled=1")
        return {
            "bot": bot.status(),
            "stats": {"today": agg(midnight), "week": agg(midnight - 6 * 86400),
                      "month": agg(midnight - 29 * 86400), "all": agg(0),
                      "pending": db.one("SELECT COUNT(*) AS n FROM orders WHERE delivered=-1 AND status='paid'")["n"]},
            "days": days,
            "low_stock": [l for l in lots if l["left"] <= l["low_stock"]],
            "events": db.q("SELECT * FROM events ORDER BY id DESC LIMIT 12"),
        }

    @app.get("/api/events", dependencies=[Depends(auth)])
    def events(limit: int = 200, level: str | None = None):
        if level:
            return db.q("SELECT * FROM events WHERE level=? ORDER BY id DESC LIMIT ?", (level, min(limit, 1000)))
        return db.q("SELECT * FROM events ORDER BY id DESC LIMIT ?", (min(limit, 1000),))

    @app.post("/api/bot/{action}", dependencies=[Depends(auth)])
    def bot_action(action: str):
        if action == "start":
            bot.start()
        elif action == "stop":
            bot.stop()
            db.log("info", "bot", "Бот остановлен из панели")
        elif action == "restart":
            bot.restart()
        elif action == "raise":
            bot.raise_now()
        else:
            raise HTTPException(404)
        return {"ok": True}

    # ------------------------------------------------------------ автоответы
    @app.get("/api/rules", dependencies=[Depends(auth)])
    def rules():
        return db.q("SELECT * FROM rules ORDER BY id")

    def _rule_values(d: dict):
        trig, resp = str(d.get("trigger") or "").strip(), str(d.get("response") or "").strip()
        if not trig or not resp:
            raise HTTPException(400, "Заполни триггер и ответ")
        mode = d.get("match") if d.get("match") in ("exact", "contains", "regex") else "contains"
        return int(bool(d.get("enabled", True))), trig, mode, resp

    @app.post("/api/rules", dependencies=[Depends(auth)])
    def rule_add(d: dict = Body(...)):
        rid = db.run("INSERT INTO rules(enabled, trigger, match, response) VALUES (?,?,?,?)", _rule_values(d))
        return {"id": rid}

    @app.put("/api/rules/{rid}", dependencies=[Depends(auth)])
    def rule_edit(rid: int, d: dict = Body(...)):
        db.run("UPDATE rules SET enabled=?, trigger=?, match=?, response=? WHERE id=?", (*_rule_values(d), rid))
        return {"ok": True}

    @app.delete("/api/rules/{rid}", dependencies=[Depends(auth)])
    def rule_del(rid: int):
        db.run("DELETE FROM rules WHERE id=?", (rid,))
        return {"ok": True}

    # ------------------------------------------------------------ склад / автовыдача
    @app.get("/api/lots", dependencies=[Depends(auth)])
    def lots():
        return db.q("SELECT l.*, (SELECT COUNT(*) FROM stock s WHERE s.lot_id=l.id) AS left FROM lots l ORDER BY l.id")

    def _lot_values(d: dict):
        name, match, tpl = (str(d.get(k) or "").strip() for k in ("name", "match", "template"))
        if not match or not tpl:
            raise HTTPException(400, "Заполни «часть названия лота» и шаблон выдачи")
        return (int(bool(d.get("enabled", True))), name or match, match, tpl,
                int(bool(d.get("per_order"))), max(0, int(d.get("low_stock") or 0)))

    @app.post("/api/lots", dependencies=[Depends(auth)])
    def lot_add(d: dict = Body(...)):
        lid = db.run("INSERT INTO lots(enabled, name, match, template, per_order, low_stock) VALUES (?,?,?,?,?,?)",
                     _lot_values(d))
        if d.get("items"):
            db.add_stock(lid, str(d["items"]).splitlines())
        return {"id": lid}

    @app.put("/api/lots/{lid}", dependencies=[Depends(auth)])
    def lot_edit(lid: int, d: dict = Body(...)):
        db.run("UPDATE lots SET enabled=?, name=?, match=?, template=?, per_order=?, low_stock=? WHERE id=?",
               (*_lot_values(d), lid))
        return {"ok": True}

    @app.delete("/api/lots/{lid}", dependencies=[Depends(auth)])
    def lot_del(lid: int):
        db.run("DELETE FROM stock WHERE lot_id=?", (lid,))
        db.run("DELETE FROM lots WHERE id=?", (lid,))
        return {"ok": True}

    @app.get("/api/lots/{lid}/stock", dependencies=[Depends(auth)])
    def stock_get(lid: int):
        return db.q("SELECT id, item, added_at FROM stock WHERE lot_id=? ORDER BY id", (lid,))

    @app.post("/api/lots/{lid}/stock", dependencies=[Depends(auth)])
    def stock_add(lid: int, d: dict = Body(...)):
        if not db.one("SELECT id FROM lots WHERE id=?", (lid,)):
            raise HTTPException(404, "Лот не найден")
        lines = str(d.get("items") or "").splitlines()
        if d.get("unique"):
            have = {r["item"] for r in db.q("SELECT item FROM stock WHERE lot_id=?", (lid,))}
            seen, uniq = set(), []
            for x in (l.strip() for l in lines):
                if x and x not in have and x not in seen:
                    seen.add(x)
                    uniq.append(x)
            lines = uniq
        n = db.add_stock(lid, lines)
        db.log("info", "stock", f"На склад добавлено {n} шт.")
        return {"added": n, "left": db.stock_count(lid)}

    @app.put("/api/lots/{lid}/stock", dependencies=[Depends(auth)])
    def stock_replace(lid: int, d: dict = Body(...)):
        db.run("DELETE FROM stock WHERE lot_id=?", (lid,))
        n = db.add_stock(lid, str(d.get("items") or "").splitlines())
        return {"left": n}

    # ------------------------------------------------------------ заказы
    @app.get("/api/orders", dependencies=[Depends(auth)])
    def orders(q: str = "", status: str = "", limit: int = 300):
        sql, args = "SELECT * FROM orders WHERE 1=1", []
        if q:
            sql += " AND (id LIKE ? OR buyer LIKE ? OR description LIKE ?)"
            args += [f"%{q}%"] * 3
        if status == "problem":
            sql += " AND delivered=-1"
        elif status:
            sql += " AND status=?"
            args.append(status)
        sql += " ORDER BY created_at DESC LIMIT ?"
        args.append(min(limit, 2000))
        return db.q(sql, args)

    @app.post("/api/orders/{oid}/deliver", dependencies=[Depends(auth)])
    def order_deliver(oid: str):
        ok, msg = bot.deliver(oid, manual=True)
        if not ok:
            raise HTTPException(400, msg)
        return {"ok": True, "message": msg}

    # ------------------------------------------------------------ чаты
    @app.get("/api/chats", dependencies=[Depends(auth)])
    def chats():
        return bot.chats()

    @app.get("/api/chats/{cid}", dependencies=[Depends(auth)])
    def chat_history(cid: str, name: str | None = None):
        return bot.history(cid, name)

    @app.post("/api/chats/{cid}/send", dependencies=[Depends(auth)])
    def chat_send(cid: str, d: dict = Body(...)):
        text = str(d.get("text") or "").strip()
        if not text:
            raise HTTPException(400, "Пустое сообщение")
        target = int(cid) if cid.isdigit() else cid
        if not bot.send(target, text, d.get("name"), by_bot=False):
            raise HTTPException(502, "Не удалось отправить — смотри журнал")
        return {"ok": True}

    # ------------------------------------------------------------ настройки
    @app.get("/api/settings", dependencies=[Depends(auth)])
    def settings_get():
        key = config.get("golden_key") or ""
        tg = config.get("telegram")
        tg["token"] = ("••••" + tg["token"][-4:]) if tg.get("token") else ""
        return {"has_key": bool(key), "key_hint": ("••••" + key[-4:]) if key else "",
                "user_agent": config.get("user_agent"), "demo": config.demo,
                "bot": config.get("bot"), "telegram": tg,
                "panel": {"host": config.get("panel", "host"), "port": config.get("panel", "port")},
                "vars": VARS_HELP}

    @app.put("/api/settings", dependencies=[Depends(auth)])
    def settings_put(d: dict = Body(...)):
        patch: dict = {}
        restart = False
        if isinstance(d.get("bot"), dict):
            allowed = set(config.get("bot"))
            patch["bot"] = {k: v for k, v in d["bot"].items() if k in allowed}
            if "poll_delay" in patch["bot"]:
                patch["bot"]["poll_delay"] = max(4, float(patch["bot"]["poll_delay"] or 6))
        if isinstance(d.get("telegram"), dict):
            t = {k: v for k, v in d["telegram"].items() if k in config.get("telegram")}
            if str(t.get("token", "")).startswith("••••"):
                t.pop("token")
            patch["telegram"] = t
        if d.get("golden_key") and not str(d["golden_key"]).startswith("••••"):
            gk = str(d["golden_key"]).strip()
            if len(gk) < 20 or not gk.isalnum():
                raise HTTPException(400, "Похоже, это не golden_key (ожидается строка из букв и цифр)")
            patch["golden_key"], patch["demo"] = gk, False
            restart = True
        if "user_agent" in d and d["user_agent"] != config.get("user_agent"):
            patch["user_agent"] = str(d["user_agent"]).strip()
            restart = True
        if "demo" in d and bool(d["demo"]) != config.demo:
            if not d["demo"] and not (patch.get("golden_key") or config.get("golden_key")):
                raise HTTPException(400, "Сначала укажи golden_key")
            patch["demo"] = bool(d["demo"])
            restart = True
        if isinstance(d.get("panel"), dict):
            pp = {}
            if d["panel"].get("host") in ("127.0.0.1", "0.0.0.0"):
                pp["host"] = d["panel"]["host"]
            if str(d["panel"].get("port", "")).isdigit():
                pp["port"] = int(d["panel"]["port"])
            if d["panel"].get("new_password"):
                if len(d["panel"]["new_password"]) < 6:
                    raise HTTPException(400, "Пароль минимум 6 символов")
                pp["password_hash"] = hash_password(d["panel"]["new_password"])
            patch["panel"] = pp
        config.update(patch)
        if restart:
            db.log("info", "bot", "Настройки аккаунта изменены — перезапуск бота")
            bot.restart()
        return {"ok": True, "restarted": restart}

    @app.post("/api/settings/forget_key", dependencies=[Depends(auth)])
    def forget_key():
        config.update({"golden_key": "", "demo": True})
        db.log("warn", "bot", "golden_key удалён с этого устройства")
        bot.restart()
        return {"ok": True}

    @app.post("/api/telegram/test", dependencies=[Depends(auth)])
    def tg_test():
        ok, info = telegram.send_now("🔔 FunPilot: тестовое уведомление. Всё работает!")
        if not ok:
            raise HTTPException(400, f"Telegram: {info}")
        return {"ok": True}

    # ------------------------------------------------------------ демо
    @app.post("/api/demo/{what}", dependencies=[Depends(auth)])
    def demo(what: str, d: dict = Body(default={})):
        try:
            if what == "message":
                return bot.simulate_message(d.get("buyer"), d.get("text"))
            if what == "order":
                return bot.simulate_order()
            if what == "confirm":
                bot.on_order_status(str(d.get("id")), "closed")
                return {"ok": True}
        except RuntimeError as e:
            raise HTTPException(400, str(e))
        raise HTTPException(404)

    # ------------------------------------------------------------ статика
    @app.exception_handler(HTTPException)
    async def http_err(_, exc: HTTPException):
        return JSONResponse({"error": exc.detail}, status_code=exc.status_code)

    @app.get("/")
    def index():
        return FileResponse(os.path.join(STATIC, "index.html"), headers={"Cache-Control": "no-cache"})

    @app.get("/sw.js")
    def service_worker():
        return FileResponse(os.path.join(STATIC, "sw.js"), media_type="application/javascript",
                            headers={"Cache-Control": "no-cache"})

    @app.middleware("http")
    async def security_headers(request: Request, call_next):
        resp = await call_next(request)
        resp.headers["X-Frame-Options"] = "DENY"
        resp.headers["X-Content-Type-Options"] = "nosniff"
        resp.headers["Referrer-Policy"] = "no-referrer"
        return resp

    app.mount("/static", StaticFiles(directory=STATIC), name="static")
    return app
