package com.funpilot.mobile;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private SharedPreferences prefs;
    private ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout root, content;
    private EditText server, password;
    private Spinner mode;
    private TextView status, details, message;
    private String cookie = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("funpilot", MODE_PRIVATE);
        cookie = prefs.getString("cookie", "");
        showHome();
    }

    private int dp(int n) { return (int)(n * getResources().getDisplayMetrics().density); }
    private TextView text(String value, int size, boolean bold) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size);
        v.setTextColor(Color.WHITE); if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }
    private void addSpace(LinearLayout box, int h) {
        View v = new View(this); box.addView(v, new LinearLayout.LayoutParams(1, dp(h)));
    }
    private Button button(String label, Runnable action) {
        Button b = new Button(this); b.setText(label); b.setOnClickListener(v -> action.run()); return b;
    }
    private void base(String subtitle) {
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(20)); root.setBackgroundColor(Color.rgb(17,19,24));
        ScrollView scroll = new ScrollView(this); content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL); scroll.addView(content);
        TextView title = text("FunPilot", 30, true); root.addView(title);
        TextView sub = text(subtitle, 14, false); sub.setTextColor(Color.LTGRAY); root.addView(sub);
        addSpace(root, 18); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }
    private void showHome() {
        base("Нативное управление ботом");
        TextView label = text("Режим подключения", 16, true); content.addView(label);
        mode = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                new String[]{"Локальный ПК", "VPS"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mode.setAdapter(adapter);
        mode.setSelection(prefs.getString("mode", "vps").equals("pc") ? 0 : 1);
        content.addView(mode);
        addSpace(content, 8);
        server = new EditText(this); server.setSingleLine(true); server.setTextColor(Color.WHITE);
        server.setHintTextColor(Color.GRAY); server.setHint("https://адрес-сервера или http://192.168.x.x:8080");
        server.setText(prefs.getString("url", "")); content.addView(server);
        addSpace(content, 8);
        password = new EditText(this); password.setSingleLine(true); password.setTextColor(Color.WHITE);
        password.setHintTextColor(Color.GRAY); password.setHint("Пароль панели FunPilot");
        password.setInputType(129); content.addView(password);
        addSpace(content, 8);
        message = text("", 13, false); message.setTextColor(Color.rgb(255,190,90)); content.addView(message);
        content.addView(button("Подключиться", this::connect));
        addSpace(content, 8);
        status = text("Не подключено", 20, true); content.addView(status);
        details = text("Укажи адрес панели и пароль. Для нового сервера пароль создаётся при первом запуске панели.", 14, false);
        details.setTextColor(Color.LTGRAY); content.addView(details);
        addSpace(content, 12);
        content.addView(button("Обновить статус", this::refreshStatus));
        content.addView(button("Запустить бота", () -> botAction("start")));
        content.addView(button("Остановить бота", () -> botAction("stop")));
        content.addView(button("Перезапустить бота", () -> botAction("restart")));
        addSpace(content, 8);
        content.addView(button("Отключиться", () -> { cookie=""; prefs.edit().remove("cookie").apply(); status.setText("Отключено"); }));
    }
    private String baseUrl() {
        String u = server.getText().toString().trim().replaceAll("/+$", "");
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        return u;
    }
    private boolean validTransport(String u) {
        if (u.startsWith("https://")) return true;
        String host = u.substring(7).split("/")[0].split(":")[0].toLowerCase();
        return host.equals("localhost") || host.equals("127.0.0.1") || host.matches("192\\.168\\..*")
                || host.matches("10\\..*") || host.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..*");
    }
    private JSONObject request(String path, String method, JSONObject body) throws Exception {
        String u = prefs.getString("url", "");
        HttpURLConnection c = (HttpURLConnection)new URL(u + path).openConnection();
        c.setRequestMethod(method); c.setConnectTimeout(8000); c.setReadTimeout(10000);
        c.setRequestProperty("Accept", "application/json");
        if (!cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
        if (body != null) {
            c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try(OutputStream os=c.getOutputStream()){ os.write(body.toString().getBytes("UTF-8")); }
        }
        int code=c.getResponseCode();
        String set=c.getHeaderField("Set-Cookie");
        if(set!=null && set.contains("fp_session=")) {
            String part=set.split(";",2)[0]; cookie=part; prefs.edit().putString("cookie",cookie).apply();
        }
        InputStream is=code>=400?c.getErrorStream():c.getInputStream();
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        if(is!=null){ byte[] buf=new byte[4096]; int n; while((n=is.read(buf))>0)out.write(buf,0,n); is.close(); }
        String raw=out.toString("UTF-8"); c.disconnect();
        JSONObject result=raw.isEmpty()?new JSONObject():new JSONObject(raw);
        if(code>=400) throw new IOException(result.optString("error","HTTP "+code));
        return result;
    }
    private void connect() {
        String u=baseUrl();
        final String enteredPassword = password.getText().toString();
        if(u.isEmpty()){ message.setText("Укажи адрес сервера."); return; }
        if(!validTransport(u)){ message.setText("Для VPS нужен HTTPS. HTTP разрешён только в локальной сети."); return; }
        prefs.edit().putString("url",u).putString("mode",mode.getSelectedItemPosition()==0?"pc":"vps").apply();
        message.setText("Подключаюсь…");
        io.execute(() -> {
            try {
                JSONObject auth=request("/api/auth","GET",null);
                if(!auth.optBoolean("logged")) {
                    String pw=enteredPassword;
                    if(pw.length()<6) throw new IOException(auth.optBoolean("setup") ?
                            "Создай пароль панели (минимум 6 символов)." : "Введи пароль панели.");
                    JSONObject data=new JSONObject(); data.put("password",pw);
                    request(auth.optBoolean("setup")?"/api/setup":"/api/login","POST",data);
                }
                runOnUiThread(() -> { message.setText("Подключено."); refreshStatus(); });
            } catch(Exception e){ runOnUiThread(() -> message.setText("Ошибка: "+e.getMessage())); }
        });
    }
    private void refreshStatus() {
        if(prefs.getString("url","").isEmpty()) return;
        io.execute(() -> {
            try {
                JSONObject s=request("/api/status","GET",null);
                JSONObject bot=s.getJSONObject("bot"), stats=s.getJSONObject("stats");
                String state=bot.optString("state","unknown");
                String summary="Состояние: "+state+"\nРежим: "+(bot.optBoolean("demo")?"ДЕМО":"FunPay")+
                        "\nЗаказы сегодня: "+stats.getJSONObject("today").optInt("count")+
                        "\nВыручка сегодня: "+stats.getJSONObject("today").optDouble("sum")+
                        "\nПроблемные заказы: "+stats.optInt("pending")+
                        "\nПользователь: "+bot.optString("username","—");
                runOnUiThread(() -> { status.setText(state.equals("online")?"Бот онлайн":"Бот: "+state); details.setText(summary); });
            } catch(Exception e){ runOnUiThread(() -> { status.setText("Нет соединения"); details.setText(e.getMessage()); }); }
        });
    }
    private void botAction(String action) {
        io.execute(() -> {
            try { request("/api/bot/"+action,"POST",new JSONObject());
                runOnUiThread(() -> { message.setText("Команда отправлена: "+action); refreshStatus(); });
            } catch(Exception e){ runOnUiThread(() -> message.setText("Ошибка: "+e.getMessage())); }
        });
    }
    @Override protected void onDestroy(){ super.onDestroy(); io.shutdownNow(); }
}
