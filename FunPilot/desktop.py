"""Нативное настольное приложение FunPilot для Windows (Tkinter)."""
from __future__ import annotations
import logging
import os
import threading
import tkinter as tk
from tkinter import ttk, messagebox

from core.bot import Bot
from core.config import Config, DATA_DIR
from core.db import DB
from core.telegram import Telegram
from app import seed

class FunPilotDesktop:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("FunPilot")
        self.root.geometry("760x520")
        self.root.minsize(620, 420)
        self.root.configure(bg="#111318")
        logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s: %(message)s")
        self.config = Config()
        self.db = DB(os.path.join(DATA_DIR, "funpilot.db"))
        seed(self.db, self.config.demo)
        self.telegram = Telegram(self.config)
        self.bot = Bot(self.config, self.db, self.telegram)
        self._closing = False
        self._build()
        if self.config.get("bot", "autostart"):
            self.bot.start()
        self._refresh()

    def _build(self):
        style = ttk.Style()
        style.theme_use("clam")
        style.configure("TFrame", background="#111318")
        style.configure("TLabel", background="#111318", foreground="#f2f4f8")
        style.configure("Title.TLabel", font=("Segoe UI", 22, "bold"))
        style.configure("TButton", padding=9)
        outer = ttk.Frame(self.root, padding=22); outer.pack(fill="both", expand=True)
        ttk.Label(outer, text="FunPilot", style="Title.TLabel").pack(anchor="w")
        ttk.Label(outer, text="Нативное управление локальным ботом").pack(anchor="w", pady=(2,18))
        self.state = ttk.Label(outer, text="Состояние: запуск…", font=("Segoe UI", 15, "bold"))
        self.state.pack(anchor="w", pady=8)
        self.info = ttk.Label(outer, text=""); self.info.pack(anchor="w", pady=4)
        actions = ttk.Frame(outer); actions.pack(anchor="w", pady=14)
        ttk.Button(actions, text="Запустить", command=self.bot.start).pack(side="left", padx=(0,8))
        ttk.Button(actions, text="Остановить", command=self.bot.stop).pack(side="left", padx=8)
        ttk.Button(actions, text="Перезапустить", command=self.bot.restart).pack(side="left", padx=8)
        ttk.Button(actions, text="Открыть веб-панель", command=self._open_panel).pack(side="left", padx=8)
        ttk.Label(outer, text="Последние события", font=("Segoe UI", 12, "bold")).pack(anchor="w", pady=(18,6))
        self.log = tk.Listbox(outer, bg="#1c2029", fg="#e8eaf0", relief="flat",
                              selectbackground="#39445b", height=12)
        self.log.pack(fill="both", expand=True)
        self.root.protocol("WM_DELETE_WINDOW", self._close)

    def _open_panel(self):
        import webbrowser
        import socket
        port = self.config.get("panel", "port")
        webbrowser.open(f"http://127.0.0.1:{port}")

    def _refresh(self):
        if self._closing: return
        s = self.bot.status()
        self.state.configure(text=f"Состояние: {s['state']}")
        self.info.configure(text=f"Аккаунт: {s.get('username') or '—'}    Режим: {'ДЕМО' if s['demo'] else 'FunPay'}")
        try:
            rows = self.db.q("SELECT ts, level, text FROM events ORDER BY id DESC LIMIT 30")
            self.log.delete(0, tk.END)
            for row in rows:
                import datetime
                stamp = datetime.datetime.fromtimestamp(row["ts"]).strftime("%H:%M:%S")
                self.log.insert(tk.END, f"{stamp} [{row['level']}] {row['text']}")
        except Exception:
            pass
        self.root.after(1500, self._refresh)

    def _close(self):
        self._closing = True
        self.bot.stop(wait=False)
        self.root.destroy()

def main():
    root = tk.Tk()
    FunPilotDesktop(root)
    root.mainloop()

if __name__ == "__main__":
    main()
