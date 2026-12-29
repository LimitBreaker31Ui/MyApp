package com.wholesale.pos;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class Db extends SQLiteOpenHelper {
    public static class Product {
        public long id, price, cost = -1;
        public String name = "", unit = "pcs";
        public BigDecimal stock = BigDecimal.ZERO;
    }

    public static class Customer {
        public long id;
        public String name = "", shop = "", phone = "";
    }

    private static final String CUSTOMERS =
            "CREATE TABLE customers(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, shop TEXT, phone TEXT)";

    public Db(Context c) { super(c, "pos.db", null, 2); }

    @Override public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE products(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, unit TEXT, price INTEGER, stock TEXT, cost INTEGER DEFAULT -1)");
        d.execSQL("CREATE TABLE bills(id INTEGER PRIMARY KEY AUTOINCREMENT, data TEXT)");
        d.execSQL(CUSTOMERS);
    }

    @Override public void onUpgrade(SQLiteDatabase d, int from, int to) {
        if (from < 2) {
            d.execSQL("ALTER TABLE products ADD COLUMN cost INTEGER DEFAULT -1");
            d.execSQL(CUSTOMERS);
        }
    }

    public List<Product> products(String search) {
        List<Product> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,name,unit,price,stock,cost FROM products WHERE name LIKE ? ORDER BY name COLLATE NOCASE",
                new String[]{"%" + search + "%"})) {
            while (c.moveToNext()) {
                Product p = new Product();
                p.id = c.getLong(0); p.name = c.getString(1); p.unit = c.getString(2);
                p.price = c.getLong(3); p.stock = new BigDecimal(c.getString(4)); p.cost = c.getLong(5);
                list.add(p);
            }
        }
        return list;
    }

    public long save(Product p) {
        ContentValues v = new ContentValues();
        v.put("name", p.name); v.put("unit", p.unit); v.put("price", p.price);
        v.put("stock", p.stock.toPlainString()); v.put("cost", p.cost);
        if (p.id == 0) p.id = getWritableDatabase().insertOrThrow("products", null, v);
        else getWritableDatabase().update("products", v, "id=?", new String[]{"" + p.id});
        return p.id;
    }

    public List<Customer> customers(String search) {
        List<Customer> list = new ArrayList<>();
        String like = "%" + search + "%";
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,name,shop,phone FROM customers WHERE name LIKE ? OR shop LIKE ? OR phone LIKE ? ORDER BY name COLLATE NOCASE",
                new String[]{like, like, like})) {
            while (c.moveToNext()) {
                Customer x = new Customer();
                x.id = c.getLong(0); x.name = c.getString(1); x.shop = c.getString(2); x.phone = c.getString(3);
                list.add(x);
            }
        }
        return list;
    }

    public void save(Customer x) {
        ContentValues v = new ContentValues();
        v.put("name", x.name); v.put("shop", x.shop); v.put("phone", x.phone);
        if (x.id == 0) getWritableDatabase().insertOrThrow("customers", null, v);
        else getWritableDatabase().update("customers", v, "id=?", new String[]{"" + x.id});
    }

    public void delete(String table, long id) { getWritableDatabase().delete(table, "id=?", new String[]{"" + id}); }

    public long nextBillId() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT IFNULL(MAX(id),0)+1 FROM bills", null)) {
            c.moveToFirst();
            return c.getLong(0);
        }
    }

    /** Saves the bill and reduces stock in one transaction. */
    public void saveBill(Receipt.Bill b) throws JSONException {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("data", "{}");
            b.number = d.insertOrThrow("bills", null, v);
            v.put("data", json(b).toString());
            d.update("bills", v, "id=?", new String[]{"" + b.number});
            for (Receipt.Line l : b.lines) {
                try (Cursor c = d.rawQuery("SELECT stock FROM products WHERE id=?", new String[]{"" + l.productId})) {
                    if (!c.moveToFirst()) continue;
                    ContentValues s = new ContentValues();
                    s.put("stock", new BigDecimal(c.getString(0)).subtract(l.qty).toPlainString());
                    d.update("products", s, "id=?", new String[]{"" + l.productId});
                }
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    public List<Receipt.Bill> bills() throws JSONException {
        List<Receipt.Bill> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT data FROM bills ORDER BY id DESC", null)) {
            while (c.moveToNext()) list.add(bill(new JSONObject(c.getString(0))));
        }
        return list;
    }

    private static Receipt.Bill bill(JSONObject o) throws JSONException {
        Receipt.Bill b = new Receipt.Bill();
        b.number = o.getLong("number"); b.no = o.optString("no", "" + b.number);
        b.date = o.getString("date"); b.time = o.optLong("time", 0);
        if (b.time == 0) {
            try { b.time = new SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.US).parse(b.date).getTime(); }
            catch (ParseException e) { b.time = 0; }
        }
        b.customer = o.optString("customer"); b.shopName = o.optString("shop"); b.phone = o.optString("phone");
        b.discount = o.getLong("discount"); b.paid = o.getLong("paid");
        JSONArray a = o.getJSONArray("lines");
        for (int i = 0; i < a.length(); i++) {
            JSONObject l = a.getJSONObject(i);
            b.lines.add(new Receipt.Line(l.getLong("id"), l.getString("name"), l.getString("unit"),
                    new BigDecimal(l.getString("qty")), l.getLong("price"), l.optLong("cost", -1),
                    new BigDecimal(l.optString("percent", "0"))));
        }
        return b;
    }

    private static JSONObject json(Receipt.Bill b) throws JSONException {
        JSONArray a = new JSONArray();
        for (Receipt.Line l : b.lines)
            a.put(new JSONObject().put("id", l.productId).put("name", l.name).put("unit", l.unit)
                    .put("qty", l.qty.toPlainString()).put("price", l.price).put("cost", l.cost)
                    .put("percent", l.percent.toPlainString()));
        return new JSONObject().put("number", b.number).put("no", b.no).put("date", b.date).put("time", b.time)
                .put("customer", b.customer).put("shop", b.shopName).put("phone", b.phone)
                .put("discount", b.discount).put("paid", b.paid).put("lines", a);
    }

    private static final String[] TABLES = {"products", "bills", "customers"};

    public JSONObject export() throws JSONException {
        JSONObject root = new JSONObject();
        for (String table : TABLES) {
            JSONArray rows = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM " + table, null)) {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    for (int i = 0; i < c.getColumnCount(); i++) o.put(c.getColumnName(i), c.getString(i));
                    rows.put(o);
                }
            }
            root.put(table, rows);
        }
        return root;
    }

    public void restore(JSONObject root) throws JSONException {
        root.getJSONArray("products");
        root.getJSONArray("bills");
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            for (String table : TABLES) {
                JSONArray rows = root.optJSONArray(table); // old backups have no customers
                d.delete(table, null, null);
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject o = rows.getJSONObject(i);
                    ContentValues v = new ContentValues();
                    java.util.Iterator<String> keys = o.keys();
                    while (keys.hasNext()) { String k = keys.next(); v.put(k, o.getString(k)); }
                    d.insertOrThrow(table, null, v);
                }
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }
}
