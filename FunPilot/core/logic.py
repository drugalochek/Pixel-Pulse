"""Чистая логика без сети: шаблоны, правила автоответа, подбор лота."""
from __future__ import annotations

import re
import time
from datetime import datetime

VARS_HELP = {
    "$username": "ник покупателя",
    "$order_id": "номер заказа",
    "$product": "выданный товар (каждая единица с новой строки)",
    "$lot": "название лота",
    "$amount": "количество",
    "$price": "сумма заказа",
    "$date": "текущая дата и время",
}


def render(template: str, **values) -> str:
    """Подставляет $переменные. Неизвестные переменные остаются как есть."""
    values.setdefault("date", datetime.now().strftime("%d.%m.%Y %H:%M"))
    out = template or ""
    # длинные имена первыми, чтобы $order_id не сломался о $order
    for key in sorted(values, key=len, reverse=True):
        out = out.replace("$" + key, "" if values[key] is None else str(values[key]))
    return out


def normalize(text: str) -> str:
    return re.sub(r"\s+", " ", (text or "").strip().lower().replace("ё", "е"))


def rule_matches(rule: dict, text: str) -> bool:
    if not rule.get("enabled", 1):
        return False
    trigger = rule.get("trigger") or ""
    mode = rule.get("match") or "contains"
    if mode == "regex":
        try:
            return re.search(trigger, text or "", re.IGNORECASE) is not None
        except re.error:
            return False
    msg, trig = normalize(text), normalize(trigger)
    if not trig:
        return False
    variants = [t.strip() for t in trig.split("|") if t.strip()]   # "привет|здравствуйте"
    if mode == "exact":
        return msg in variants
    return any(v in msg for v in variants)


def find_rule(rules: list[dict], text: str) -> dict | None:
    for r in rules:
        if rule_matches(r, text):
            return r
    return None


def find_lot(lots: list[dict], description: str) -> dict | None:
    """Подбирает правило автовыдачи по описанию заказа. Побеждает самое длинное совпадение."""
    desc = normalize(description)
    best = None
    for lot in lots:
        if not lot.get("enabled", 1):
            continue
        m = normalize(lot.get("match"))
        if m and m in desc and (best is None or len(m) > len(normalize(best["match"]))):
            best = lot
    return best


def greeting_due(last_ts: float | None, cooldown_hours: float, now: float | None = None) -> bool:
    now = now or time.time()
    return last_ts is None or (now - last_ts) >= cooldown_hours * 3600
