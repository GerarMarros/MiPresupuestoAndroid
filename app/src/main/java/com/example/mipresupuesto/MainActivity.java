package com.example.mipresupuesto;

import android.app.*;
import android.os.*;
import android.content.*;
import android.webkit.*;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.*;
import java.util.*;

public class MainActivity extends Activity {
    private WebView web;
    private DB db;
    private static final int NOTIFY_REQ = 77;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        db = new DB(this);
        getWindow().setStatusBarColor(Color.rgb(245,246,248));
        getWindow().setNavigationBarColor(Color.rgb(245,246,248));
        if (Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(245,246,248));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
        createChannel();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, NOTIFY_REQ);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel("payments", "Recordatorios de pago", NotificationManager.IMPORTANCE_DEFAULT);
            c.setDescription("Avisos para actualizar tu presupuesto en fecha de pago");
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
    }

    private void schedule(int day, int id) {
        if (day < 1 || day > 31) return;
        Calendar now = Calendar.getInstance();
        Calendar next = (Calendar) now.clone();
        next.set(Calendar.DAY_OF_MONTH, Math.min(day, next.getActualMaximum(Calendar.DAY_OF_MONTH)));
        next.set(Calendar.HOUR_OF_DAY, 9); next.set(Calendar.MINUTE, 0); next.set(Calendar.SECOND, 0);
        if (next.getTimeInMillis() <= now.getTimeInMillis()) {
            next.add(Calendar.MONTH, 1);
            next.set(Calendar.DAY_OF_MONTH, Math.min(day, next.getActualMaximum(Calendar.DAY_OF_MONTH)));
        }
        Intent i = new Intent(this, PayReminderReceiver.class);
        i.putExtra("id", id);
        PendingIntent pi = PendingIntent.getBroadcast(this, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager am = (AlarmManager)getSystemService(ALARM_SERVICE);
        am.setRepeating(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), AlarmManager.INTERVAL_DAY * 30, pi);
    }

    public class Bridge {
        @JavascriptInterface public String state() { return db.state().toString(); }
        @JavascriptInterface public String saveSalary(double salary, String frequency, int d1, int d2) {
            if (salary < 0) return err("El salario no puede ser negativo.");
            JSONObject st = db.state();
            if (st.optDouble("spent") + st.optJSONObject("savings").optDouble("amount") > salary)
                return err("El salario no puede ser menor que tus gastos y ahorros actuales.");
            db.getWritableDatabase().execSQL("UPDATE settings SET salary=?,frequency=?,day1=?,day2=? WHERE id=1", new Object[]{salary,frequency,d1,d2});
            schedule(d1, 1); if ("quincenal".equals(frequency)) schedule(d2, 2);
            return state();
        }
        @JavascriptInterface public String addCategory(String name, double budget) {
            if (name == null || name.trim().isEmpty() || budget < 0) return err("Revisa el nombre y el presupuesto.");
            JSONObject s=db.state();
            if (s.optDouble("budgets")+budget > s.optJSONObject("settings").optDouble("salary")) return err("Los presupuestos no pueden superar tu salario.");
            db.getWritableDatabase().execSQL("INSERT INTO categories(name,budget) VALUES(?,?)",new Object[]{name.trim(),budget});
            return state();
        }
        @JavascriptInterface public String deleteCategory(int id) {
            SQLiteDatabase x=db.getWritableDatabase(); x.execSQL("DELETE FROM expenses WHERE category_id=?",new Object[]{id}); x.execSQL("DELETE FROM categories WHERE id=?",new Object[]{id}); return state();
        }
        @JavascriptInterface public String addExpense(int cid,double amount,String note) {
            if(amount<=0)return err("El gasto debe ser mayor que cero.");
            SQLiteDatabase x=db.getWritableDatabase();
            Cursor c=x.rawQuery("SELECT budget FROM categories WHERE id=?",new String[]{""+cid});
            if(!c.moveToFirst()){c.close();return err("Contador no encontrado.");}
            double budget=c.getDouble(0);c.close();
            Cursor q=x.rawQuery("SELECT COALESCE(SUM(amount),0) FROM expenses WHERE category_id=?",new String[]{""+cid});q.moveToFirst();double spent=q.getDouble(0);q.close();
            JSONObject s=db.state();
            if(spent+amount>budget)return err("Este gasto supera el límite del contador.");
            if(s.optDouble("spent")+amount+s.optJSONObject("savings").optDouble("amount")>s.optJSONObject("settings").optDouble("salary"))return err("Este gasto supera tu salario disponible.");
            x.execSQL("INSERT INTO expenses(category_id,amount,note,spent_on) VALUES(?,?,?,?)",new Object[]{cid,amount,note,java.time.LocalDate.now().toString()});
            return state();
        }
        @JavascriptInterface public String saveSavings(double amount,double goal) {
            if(amount<0||goal<0)return err("No uses cantidades negativas.");
            JSONObject s=db.state();
            if(s.optDouble("spent")+amount>s.optJSONObject("settings").optDouble("salary"))return err("Tus gastos y ahorros superan el salario.");
            db.getWritableDatabase().execSQL("UPDATE savings SET amount=?,goal=? WHERE id=1",new Object[]{amount,goal});return state();
        }
        @JavascriptInterface public String addDebt(String name,double balance) {
            if(name==null||name.trim().isEmpty()||balance<0)return err("Revisa los datos de la deuda.");
            db.getWritableDatabase().execSQL("INSERT INTO debts(name,balance) VALUES(?,?)",new Object[]{name.trim(),balance});return state();
        }
        @JavascriptInterface public String payDebt(int id,double amount) {
            if(amount<=0)return err("El abono debe ser mayor que cero.");
            SQLiteDatabase x=db.getWritableDatabase();Cursor c=x.rawQuery("SELECT balance FROM debts WHERE id=?",new String[]{""+id});
            if(!c.moveToFirst()){c.close();return err("Deuda no encontrada.");}double bal=c.getDouble(0);c.close();
            if(amount>bal)return err("El abono supera el saldo pendiente.");
            x.execSQL("UPDATE debts SET balance=balance-? WHERE id=?",new Object[]{amount,id});
            x.execSQL("INSERT INTO debt_payments(debt_id,amount,paid_on) VALUES(?,?,?)",new Object[]{id,amount,java.time.LocalDate.now().toString()});return state();
        }
        @JavascriptInterface public String expenses() { return db.expenses().toString(); }
        private String err(String m){JSONObject o=new JSONObject();try{o.put("error",m);}catch(Exception e){}return o.toString();}
    }

    static class DB extends SQLiteOpenHelper {
        DB(Context c){super(c,"finanzas.db",null,1);}
        public void onCreate(SQLiteDatabase d){
            d.execSQL("CREATE TABLE settings(id INTEGER PRIMARY KEY CHECK(id=1),salary REAL DEFAULT 0,frequency TEXT DEFAULT 'mensual',day1 INTEGER DEFAULT 0,day2 INTEGER DEFAULT 0)");
            d.execSQL("INSERT INTO settings(id) VALUES(1)");
            d.execSQL("CREATE TABLE categories(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT,budget REAL)");
            d.execSQL("CREATE TABLE expenses(id INTEGER PRIMARY KEY AUTOINCREMENT,category_id INTEGER,amount REAL,note TEXT,spent_on TEXT)");
            d.execSQL("CREATE TABLE savings(id INTEGER PRIMARY KEY CHECK(id=1),amount REAL DEFAULT 0,goal REAL DEFAULT 0)");
            d.execSQL("INSERT INTO savings(id) VALUES(1)");
            d.execSQL("CREATE TABLE debts(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT,balance REAL)");
            d.execSQL("CREATE TABLE debt_payments(id INTEGER PRIMARY KEY AUTOINCREMENT,debt_id INTEGER,amount REAL,paid_on TEXT)");
        }
        public void onUpgrade(SQLiteDatabase d,int a,int b){}
        JSONObject state(){
            JSONObject o=new JSONObject();SQLiteDatabase d=getReadableDatabase();
            try{
                Cursor s=d.rawQuery("SELECT salary,frequency,day1,day2 FROM settings WHERE id=1",null);s.moveToFirst();
                JSONObject set=new JSONObject();set.put("salary",s.getDouble(0));set.put("frequency",s.getString(1));set.put("day1",s.getInt(2));set.put("day2",s.getInt(3));s.close();o.put("settings",set);
                JSONArray cats=new JSONArray();Cursor c=d.rawQuery("SELECT c.id,c.name,c.budget,COALESCE(SUM(e.amount),0) FROM categories c LEFT JOIN expenses e ON e.category_id=c.id GROUP BY c.id",null);
                double spent=0,budgets=0;while(c.moveToNext()){JSONObject z=new JSONObject();double b=c.getDouble(2),sp=c.getDouble(3);z.put("id",c.getInt(0));z.put("name",c.getString(1));z.put("budget",b);z.put("spent",sp);z.put("remaining",b-sp);cats.put(z);spent+=sp;budgets+=b;}c.close();o.put("categories",cats);o.put("spent",spent);o.put("budgets",budgets);
                Cursor sv=d.rawQuery("SELECT amount,goal FROM savings WHERE id=1",null);sv.moveToFirst();JSONObject saving=new JSONObject();saving.put("amount",sv.getDouble(0));saving.put("goal",sv.getDouble(1));sv.close();o.put("savings",saving);
                JSONArray debts=new JSONArray();Cursor de=d.rawQuery("SELECT id,name,balance FROM debts",null);while(de.moveToNext()){JSONObject z=new JSONObject();z.put("id",de.getInt(0));z.put("name",de.getString(1));z.put("balance",de.getDouble(2));debts.put(z);}de.close();o.put("debts",debts);
                o.put("available",Math.max(0,set.getDouble("salary")-spent-saving.getDouble("amount")));
            }catch(Exception e){}return o;
        }
        JSONArray expenses(){
            JSONArray a=new JSONArray();Cursor c=getReadableDatabase().rawQuery("SELECT e.id,e.amount,e.note,e.spent_on,c.name FROM expenses e JOIN categories c ON c.id=e.category_id ORDER BY e.id DESC LIMIT 40",null);
            while(c.moveToNext())try{JSONObject o=new JSONObject();o.put("id",c.getInt(0));o.put("amount",c.getDouble(1));o.put("note",c.getString(2));o.put("date",c.getString(3));o.put("category",c.getString(4));a.put(o);}catch(Exception e){}c.close();return a;
        }
    }
}
