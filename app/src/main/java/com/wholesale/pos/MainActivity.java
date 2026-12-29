package com.wholesale.pos;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.PendingIntent;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final String USB_PERMISSION = "com.wholesale.pos.USB_PERMISSION";
    private static final int EXPORT = 1, IMPORT = 2, GALLERY = 3, CAMERA = 4;

    private interface PictureUse { void use(Bitmap b) throws Exception; }

    private Db db;
    private SharedPreferences prefs;
    private SnowView background;
    private LinearLayout content;
    private Receipt.Bill bill = new Receipt.Bill();
    private byte[] waitingJob;
    private PictureUse pictureUse;
    private int pictureSize;
    private final Calendar from = Calendar.getInstance(), to = Calendar.getInstance();

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && waitingJob != null) send(waitingJob);
            else toast("USB permission was not given");
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        db = new Db(this);
        prefs = getSharedPreferences("shop", MODE_PRIVATE);
        from.set(Calendar.DAY_OF_MONTH, 1);

        FrameLayout frame = new FrameLayout(this);
        background = new SnowView(this);
        background.apply(prefs);
        frame.addView(background);
        LinearLayout root = column();
        LinearLayout tabs = new LinearLayout(this);
        String[] names = {"Bill", "Products", "Customers", "History", "Profit", "Settings"};
        for (int i = 0; i < names.length; i++) {
            final int tab = i;
            tabs.addView(button(names[i], v -> show(tab)), new LinearLayout.LayoutParams(-2, -2));
        }
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.addView(tabs);
        root.addView(tabScroll);
        content = column();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        frame.addView(root);
        setContentView(frame);

        IntentFilter f = new IntentFilter(USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(usbReceiver, f);
        show(0);
    }

    @Override protected void onDestroy() {
        unregisterReceiver(usbReceiver);
        super.onDestroy();
    }

    private void show(int tab) {
        content.removeAllViews();
        if (tab == 0) billScreen();
        else if (tab == 1) productScreen();
        else if (tab == 2) customerScreen();
        else if (tab == 3) historyScreen();
        else if (tab == 4) profitScreen();
        else settingsScreen();
    }

    // ---- Bill ----
    private void billScreen() {
        String who = bill.customer.isEmpty() ? "Select customer" : bill.customer + "  " + bill.shopName + "  " + bill.phone;
        content.addView(button(who, v -> picker("Search name, shop or phone", (search, list, dialog) -> {
            for (Db.Customer c : db.customers(search))
                list.addView(card(c.name + "\n" + c.shop + "  " + c.phone, x -> {
                    bill.customer = c.name; bill.shopName = c.shop; bill.phone = c.phone;
                    dialog.dismiss();
                    show(0);
                }));
            list.addView(button("+ New customer", x -> { dialog.dismiss(); editCustomer(new Db.Customer(), 0); }));
        })));
        content.addView(button("+ ADD ITEM", v -> picker("Search product", (search, list, dialog) -> {
            for (Db.Product p : db.products(search))
                list.addView(productCard(p, x -> { dialog.dismiss(); askQuantity(p); }));
            if (list.getChildCount() == 0) list.addView(text("No products. Add them in the Products tab."));
        })));
        for (Receipt.Line l : bill.lines) {
            String off = l.percent.signum() > 0 ? "  (-" + Receipt.number(l.percent) + "%)" : "";
            content.addView(card(l.name + "\n" + Receipt.number(l.qty) + " " + l.unit + " x " + Receipt.money(l.price) + off
                    + " = " + Receipt.money(l.total()), v -> confirm("Remove " + l.name + "?", () -> {
                bill.lines.remove(l);
                show(0);
            })));
        }
        TextView total = text("Subtotal: Rs " + Receipt.money(bill.subtotal()));
        total.setTextSize(22);
        content.addView(total);
        EditText customer = field(content, "Customer name (for walk-in customers)", bill.customer, false);
        EditText discount = field(content, "Extra discount on whole bill (Rs)", plain(bill.discount), true);
        EditText paid = field(content, "Amount paid (Rs)", plain(bill.paid), true);
        watch(customer, () -> bill.customer = customer.getText().toString());
        watch(discount, () -> bill.discount = moneyOr0(discount));
        watch(paid, () -> bill.paid = moneyOr0(paid));
        content.addView(button("SAVE & PRINT", v -> saveAndPrint()));
    }

    private long nextNumber() {
        long next = prefs.getLong("next", 0);
        return next > 0 ? next : db.nextBillId();
    }

    private void saveAndPrint() {
        if (bill.lines.isEmpty()) { toast("Add an item first"); return; }
        if (bill.discount > bill.subtotal()) { toast("Discount is more than the subtotal"); return; }
        try {
            long next = nextNumber();
            bill.no = prefs.getString("prefix", "") + next;
            bill.time = System.currentTimeMillis();
            bill.date = new SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.US).format(new Date(bill.time));
            db.saveBill(bill);
            prefs.edit().putLong("next", next + 1).apply();
            Receipt.Bill saved = bill;
            bill = new Receipt.Bill();
            show(0);
            preview(saved);
            printBill(saved);
        } catch (Exception e) { toast("Not saved: " + e.getMessage()); }
    }

    private void askQuantity(Db.Product p) {
        LinearLayout box = column();
        picture(box, Images.product(this, p.id), 160);
        box.addView(text("Available: " + Receipt.number(p.stock) + " " + p.unit));
        EditText qty = field(box, "Quantity (" + p.unit + ")", "1", true);
        EditText price = field(box, "Rate (Rs)", plain(p.price), true);
        EditText percent = field(box, "Discount % (optional)", "", true);
        form(p.name, box, () -> {
            BigDecimal q = new BigDecimal(qty.getText().toString().trim());
            long rate = Receipt.parseMoney(price.getText().toString());
            String d = percent.getText().toString().trim();
            BigDecimal off = d.isEmpty() ? BigDecimal.ZERO : new BigDecimal(d);
            if (q.signum() <= 0 || rate < 0 || off.signum() < 0 || off.compareTo(BigDecimal.valueOf(100)) > 0)
                throw new IllegalArgumentException();
            bill.lines.add(new Receipt.Line(p.id, p.name, p.unit, q, rate, p.cost, off));
            if (q.compareTo(p.stock) > 0) toast("Note: more than the available stock");
            show(0);
        });
    }

    // ---- Products ----
    private View productCard(Db.Product p, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView image = new ImageView(this);
        File f = Images.product(this, p.id);
        if (f.exists()) image.setImageBitmap(thumbnail(f));
        else image.setImageResource(android.R.drawable.ic_menu_gallery);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        row.addView(image, new LinearLayout.LayoutParams(dp(64), dp(64)));
        row.addView(text(p.name + "\nRs " + Receipt.money(p.price) + " / " + p.unit
                + "\nAvailable: " + Receipt.number(p.stock)));
        style(row);
        row.setOnClickListener(click);
        return row;
    }

    private void productScreen() {
        content.addView(button("+ NEW PRODUCT", v -> editProduct(new Db.Product())));
        EditText search = field(content, "Search", "", false);
        LinearLayout list = column();
        content.addView(list);
        Runnable fill = () -> {
            list.removeAllViews();
            for (Db.Product p : db.products(search.getText().toString()))
                list.addView(productCard(p, v -> editProduct(p)));
        };
        watch(search, fill);
        fill.run();
    }

    private void editProduct(Db.Product p) {
        LinearLayout box = column();
        Bitmap[] photo = new Bitmap[1];
        ImageView image = new ImageView(this);
        File old = Images.product(this, p.id);
        if (p.id != 0 && old.exists()) image.setImageBitmap(thumbnail(old));
        box.addView(image, new LinearLayout.LayoutParams(-1, dp(140)));
        PictureUse use = b -> { photo[0] = b; image.setImageBitmap(b); };
        box.addView(button("Picture from gallery", v -> gallery(600, use)));
        box.addView(button("Take photo with camera", v -> camera(600, use)));
        EditText name = field(box, "Product name", p.name, false);
        EditText unit = field(box, "Unit (pcs, carton, kg, dozen)", p.unit, false);
        EditText cost = field(box, "Product cost (Rs, what you pay)", p.cost < 0 ? "" : BigDecimal.valueOf(p.cost, 2).toPlainString(), true);
        EditText price = field(box, "Sale price (Rs)", plain(p.price), true);
        EditText stock = field(box, "Stock", p.stock.toPlainString(), false);
        AlertDialog[] open = new AlertDialog[1];
        if (p.id != 0) box.addView(button("DELETE PRODUCT", v -> confirm("Delete " + p.name + "?", () -> {
            db.delete("products", p.id);
            Images.product(this, p.id).delete();
            open[0].dismiss();
            show(1);
        })));
        open[0] = form(p.id == 0 ? "New product" : "Edit product", box, () -> {
            p.name = name.getText().toString().trim();
            p.unit = unit.getText().toString().trim();
            p.price = Receipt.parseMoney(price.getText().toString());
            String c = cost.getText().toString().trim();
            p.cost = c.isEmpty() ? -1 : Receipt.parseMoney(c);
            String s = stock.getText().toString().trim();
            p.stock = s.isEmpty() ? BigDecimal.ZERO : new BigDecimal(s);
            if (p.name.isEmpty() || p.price < 0) throw new IllegalArgumentException();
            long id = db.save(p);
            if (photo[0] != null) {
                try { Images.save(photo[0], Images.product(this, id), Bitmap.CompressFormat.JPEG); }
                catch (IOException e) { toast("Picture not saved"); }
            }
            show(1);
        });
    }

    // ---- Customers ----
    private void customerScreen() {
        content.addView(button("+ NEW CUSTOMER", v -> editCustomer(new Db.Customer(), 2)));
        EditText search = field(content, "Search name, shop or phone", "", false);
        LinearLayout list = column();
        content.addView(list);
        Runnable fill = () -> {
            list.removeAllViews();
            for (Db.Customer c : db.customers(search.getText().toString()))
                list.addView(card(c.name + "\n" + c.shop + "  " + c.phone, v -> editCustomer(c, 2)));
        };
        watch(search, fill);
        fill.run();
    }

    private void editCustomer(Db.Customer c, int back) {
        LinearLayout box = column();
        EditText name = field(box, "Customer name", c.name, false);
        EditText shop = field(box, "Shop name", c.shop, false);
        EditText phone = field(box, "Phone", c.phone, false);
        phone.setInputType(InputType.TYPE_CLASS_PHONE);
        AlertDialog[] open = new AlertDialog[1];
        if (c.id != 0) box.addView(button("DELETE CUSTOMER", v -> confirm("Delete " + c.name + "?", () -> {
            db.delete("customers", c.id);
            open[0].dismiss();
            show(back);
        })));
        open[0] = form(c.id == 0 ? "New customer" : "Edit customer", box, () -> {
            c.name = name.getText().toString().trim();
            c.shop = shop.getText().toString().trim();
            c.phone = phone.getText().toString().trim();
            if (c.name.isEmpty()) throw new IllegalArgumentException();
            db.save(c);
            if (back == 0) { bill.customer = c.name; bill.shopName = c.shop; bill.phone = c.phone; }
            show(back);
        });
    }

    // ---- History ----
    private void historyScreen() {
        try {
            for (Receipt.Bill b : db.bills()) {
                content.addView(card("Bill #" + b.no + "  " + b.date + "\n" + b.customer + "  Rs " + Receipt.money(b.total()),
                        v -> preview(b)));
                if (content.getChildCount() >= 200) break;
            }
        } catch (Exception e) { toast("Could not load bills: " + e.getMessage()); }
        if (content.getChildCount() == 0) content.addView(text("No bills yet."));
    }

    // ---- Profit ----
    private void profitScreen() {
        SimpleDateFormat day = new SimpleDateFormat("dd-MM-yyyy", Locale.US);
        content.addView(button("From: " + day.format(from.getTime()), v -> pickDate(from)));
        content.addView(button("To: " + day.format(to.getTime()), v -> pickDate(to)));
        Calendar start = (Calendar) from.clone(), end = (Calendar) to.clone();
        start.set(Calendar.HOUR_OF_DAY, 0); start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0); start.set(Calendar.MILLISECOND, 0);
        end.set(Calendar.HOUR_OF_DAY, 23); end.set(Calendar.MINUTE, 59);
        end.set(Calendar.SECOND, 59); end.set(Calendar.MILLISECOND, 999);
        Receipt.Report report = new Receipt.Report();
        LinearLayout list = column();
        try {
            for (Receipt.Bill b : db.bills()) {
                if (b.time < start.getTimeInMillis() || b.time > end.getTimeInMillis()) continue;
                report.add(b);
                Receipt.Report one = new Receipt.Report();
                one.add(b);
                list.addView(card("Bill #" + b.no + "  " + b.date + "\nSale " + Receipt.money(one.sales)
                        + "   Profit " + Receipt.money(one.profit), v -> preview(b)));
            }
        } catch (Exception e) { toast("Could not load bills: " + e.getMessage()); }
        String summary = Receipt.report(report, prefs.getString("shop", "My Wholesale Shop"),
                day.format(from.getTime()), day.format(to.getTime()));
        String unknown = report.unknownSales > 0 ? "\nSales without cost (not in profit): " + Receipt.money(report.unknownSales) : "";
        TextView result = card("Bills: " + report.bills + "\nSales: Rs " + Receipt.money(report.sales)
                + "\nCost: Rs " + Receipt.money(report.cost) + "\nPROFIT: Rs " + Receipt.money(report.profit) + unknown, null);
        result.setTextSize(20);
        content.addView(result);
        content.addView(button("PRINT REPORT", v -> send(job(false, summary, null))));
        content.addView(list);
    }

    private void pickDate(Calendar c) {
        new DatePickerDialog(this, (picker, y, m, d) -> {
            c.set(y, m, d);
            show(4);
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    // ---- Settings ----
    private void settingsScreen() {
        EditText shop = field(content, "Shop name", prefs.getString("shop", "My Wholesale Shop"), false);
        EditText address = field(content, "Address", prefs.getString("address", ""), false);
        EditText phone = field(content, "Phone", prefs.getString("phone", ""), false);
        EditText footer = field(content, "Footer message", prefs.getString("footer", "Thank you!"), false);
        EditText prefix = field(content, "Bill number prefix (e.g. INV-)", prefs.getString("prefix", ""), false);
        EditText next = field(content, "Next bill number", "" + nextNumber(), false);
        next.setInputType(InputType.TYPE_CLASS_NUMBER);
        CheckBox qrOn = check("Print QR code on bill", prefs.getBoolean("qr", true));
        EditText qrMessage = field(content, "Message shown when the QR code is scanned",
                prefs.getString("qrMessage", "Thank you for your business!"), false);

        content.addView(text("Receipt logo"));
        picture(content, Images.logo(this), 100);
        content.addView(button("Upload logo from gallery", v -> gallery(360, b -> {
            Images.save(b, Images.logo(this), Bitmap.CompressFormat.PNG);
            show(5);
        })));
        content.addView(button("Remove logo", v -> { Images.logo(this).delete(); show(5); }));

        content.addView(text("Background colour"));
        Spinner theme = new Spinner(this);
        theme.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, SnowView.THEMES));
        theme.setSelection(prefs.getInt("theme", 0));
        content.addView(theme);
        CheckBox snow = check("Falling snow", prefs.getBoolean("snow", true));
        SeekBar flakes = slider("Amount of snow", 200, prefs.getInt("flakes", 80));
        SeekBar speed = slider("Animation speed (left = still)", 10, prefs.getInt("speed", 5));

        content.addView(button("SAVE SETTINGS", v -> {
            long number;
            try { number = Long.parseLong(next.getText().toString().trim()); }
            catch (NumberFormatException e) { toast("Check the next bill number"); return; }
            prefs.edit().putString("shop", shop.getText().toString()).putString("address", address.getText().toString())
                    .putString("phone", phone.getText().toString()).putString("footer", footer.getText().toString())
                    .putString("prefix", prefix.getText().toString().trim()).putLong("next", number)
                    .putBoolean("qr", qrOn.isChecked()).putString("qrMessage", qrMessage.getText().toString())
                    .putInt("theme", theme.getSelectedItemPosition()).putBoolean("snow", snow.isChecked())
                    .putInt("flakes", flakes.getProgress()).putInt("speed", speed.getProgress()).apply();
            background.apply(prefs);
            toast("Saved");
        }));
        content.addView(button("TEST PRINT", v -> send(job(true,
                "PRINTER TEST\n123456789012345678901234567890123456789012345678\n", "MyApp QR test"))));
        content.addView(button("BACK UP DATA", v -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "myapp-backup.json"), EXPORT)));
        content.addView(button("RESTORE BACKUP", v -> confirm("Replace all data with a backup?", () ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT))));
    }

    // ---- Pictures and backup ----
    private void gallery(int size, PictureUse use) {
        pictureUse = use;
        pictureSize = size;
        startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), GALLERY);
    }

    private Uri cameraUri() { return Uri.parse("content://com.wholesale.pos.camera/photo.jpg"); }

    private void camera(int size, PictureUse use) {
        pictureUse = use;
        pictureSize = size;
        new File(getCacheDir(), "camera.jpg").delete();
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, cameraUri());
        i.setClipData(ClipData.newRawUri("photo", cameraUri()));
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(i, CAMERA); }
        catch (ActivityNotFoundException e) { toast("No camera app found"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK) return;
        try {
            if (request == CAMERA || request == GALLERY) {
                Uri uri = request == CAMERA ? cameraUri() : data.getData();
                if (pictureUse != null) pictureUse.use(Images.load(this, uri, pictureSize));
            } else if (request == EXPORT) {
                try (OutputStream o = getContentResolver().openOutputStream(data.getData(), "wt")) {
                    o.write(backup().getBytes("UTF-8"));
                }
                toast("Backup saved");
            } else if (request == IMPORT) {
                try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                    restore(new JSONObject(new String(readAll(in), "UTF-8")));
                }
                bill = new Receipt.Bill();
                background.apply(prefs);
                show(0);
                toast("Backup restored");
            }
        } catch (Exception e) { toast("Failed: " + e.getMessage()); }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
        return bytes.toByteArray();
    }

    /** Data, pictures and settings in one file. */
    private String backup() throws Exception {
        JSONObject root = db.export();
        JSONObject images = new JSONObject();
        File[] files = Images.dir(this).listFiles();
        if (files != null) for (File f : files) {
            try (InputStream in = new FileInputStream(f)) {
                images.put(f.getName(), Base64.encodeToString(readAll(in), Base64.NO_WRAP));
            }
        }
        root.put("images", images);
        JSONObject settings = new JSONObject();
        for (java.util.Map.Entry<String, ?> e : prefs.getAll().entrySet()) settings.put(e.getKey(), e.getValue());
        root.put("settings", settings);
        return root.toString();
    }

    private void restore(JSONObject root) throws Exception {
        db.restore(root);
        SharedPreferences.Editor edit = prefs.edit();
        edit.remove("next"); // old backups: continue after the last restored bill
        JSONObject settings = root.optJSONObject("settings");
        if (settings != null) {
            java.util.Iterator<String> keys = settings.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v = settings.get(k);
                if (k.equals("next")) edit.putLong(k, settings.getLong(k));
                else if (v instanceof Boolean) edit.putBoolean(k, (Boolean) v);
                else if (v instanceof Integer) edit.putInt(k, (Integer) v);
                else edit.putString(k, v.toString());
            }
        }
        edit.apply();
        JSONObject images = root.optJSONObject("images");
        if (images != null) {
            File[] files = Images.dir(this).listFiles();
            if (files != null) for (File f : files) f.delete();
            java.util.Iterator<String> keys = images.keys();
            while (keys.hasNext()) {
                String name = keys.next();
                if (!name.matches("(p[0-9]+\\.jpg|logo\\.png)")) continue;
                try (OutputStream out = new FileOutputStream(new File(Images.dir(this), name))) {
                    out.write(Base64.decode(images.getString(name), Base64.NO_WRAP));
                }
            }
        }
    }

    // ---- Printing ----
    private String receipt(Receipt.Bill b) {
        return Receipt.format(b, prefs.getString("shop", "My Wholesale Shop"), prefs.getString("address", ""),
                prefs.getString("phone", ""), prefs.getString("footer", "Thank you!"));
    }

    private String qrText(Receipt.Bill b) {
        if (!prefs.getBoolean("qr", true)) return null;
        return Receipt.qr(b, prefs.getString("shop", "My Wholesale Shop"),
                prefs.getString("qrMessage", "Thank you for your business!"));
    }

    private void printBill(Receipt.Bill b) { send(job(true, receipt(b), qrText(b))); }

    private byte[] job(boolean logo, String text, String qr) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            out.write(new byte[]{0x1B, '@'});
            File f = Images.logo(this);
            if (logo && f.exists()) {
                out.write(new byte[]{0x1B, 'a', 1});
                Images.raster(BitmapFactory.decodeFile(f.getPath()), out);
                out.write(new byte[]{0x1B, 'a', 0, '\n'});
            }
            out.write(text.getBytes("US-ASCII"));
            if (qr != null) {
                out.write(new byte[]{0x1B, 'a', 1});
                Images.raster(Images.qr(qr), out);
                out.write("Scan to see your bill\n".getBytes("US-ASCII"));
                out.write(new byte[]{0x1B, 'a', 0});
            }
            out.write(new byte[]{'\n', '\n', '\n', 0x1D, 'V', 66, 0});
        } catch (Exception e) { toast("Could not prepare the print: " + e.getMessage()); }
        return out.toByteArray();
    }

    private void preview(Receipt.Bill b) {
        LinearLayout box = column();
        picture(box, Images.logo(this), 90);
        TextView t = text(receipt(b));
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(11);
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.addView(t);
        box.addView(h);
        String qr = qrText(b);
        if (qr != null) {
            try {
                ImageView image = new ImageView(this);
                image.setImageBitmap(Images.qr(qr));
                box.addView(image, new LinearLayout.LayoutParams(-1, dp(220)));
            } catch (Exception e) { toast("QR code not made"); }
        }
        ScrollView s = new ScrollView(this);
        s.addView(box);
        AlertDialog d = new AlertDialog.Builder(this).setView(s)
                .setPositiveButton("Print", null).setNegativeButton("Close", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> printBill(b));
    }

    private void send(byte[] data) {
        UsbManager m = (UsbManager) getSystemService(USB_SERVICE);
        UsbDevice d = UsbPrinter.find(m);
        if (d == null) { toast("Printer not found. Check the OTG cable and power"); return; }
        if (!m.hasPermission(d)) {
            waitingJob = data;
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            m.requestPermission(d, PendingIntent.getBroadcast(this, 0,
                    new Intent(USB_PERMISSION).setPackage(getPackageName()), flags));
            return;
        }
        waitingJob = null;
        new Thread(() -> {
            try {
                synchronized (UsbPrinter.class) { UsbPrinter.print(m, d, data); }
            } catch (Exception e) { runOnUiThread(() -> toast(e.getMessage())); }
        }).start();
    }

    // ---- Small UI helpers ----
    private interface Filler { void fill(String search, LinearLayout list, AlertDialog dialog); }

    private void picker(String hint, Filler filler) {
        LinearLayout box = column();
        EditText search = field(box, hint, "", false);
        LinearLayout list = column();
        ScrollView s = new ScrollView(this);
        s.addView(list);
        box.addView(s);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).setNegativeButton("Close", null).create();
        Runnable fill = () -> {
            list.removeAllViews();
            filler.fill(search.getText().toString(), list, dialog);
        };
        watch(search, fill);
        fill.run();
        dialog.show();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private Bitmap thumbnail(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 2;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private void picture(LinearLayout parent, File f, int height) {
        if (!f.exists()) return;
        ImageView image = new ImageView(this);
        image.setImageBitmap(BitmapFactory.decodeFile(f.getPath()));
        parent.addView(image, new LinearLayout.LayoutParams(-1, dp(height)));
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(16, 8, 16, 8);
        return l;
    }
    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setTextColor(Color.rgb(30, 30, 45));
        t.setPadding(16, 16, 16, 16);
        return t;
    }
    private void style(View v) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.argb(215, 255, 255, 255));
        shape.setCornerRadius(dp(12));
        v.setBackground(shape);
        v.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(4), 0, dp(4));
        v.setLayoutParams(p);
    }
    private TextView card(String s, View.OnClickListener click) {
        TextView t = text(s);
        style(t);
        if (click != null) t.setOnClickListener(click);
        return t;
    }
    private Button button(String s, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(click);
        return b;
    }
    private CheckBox check(String label, boolean on) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setChecked(on);
        content.addView(c);
        return c;
    }
    private SeekBar slider(String label, int max, int value) {
        content.addView(text(label));
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(value);
        content.addView(s);
        return s;
    }
    private EditText field(LinearLayout parent, String label, String value, boolean number) {
        TextView t = new TextView(this);
        t.setText(label);
        parent.addView(t);
        EditText e = new EditText(this);
        e.setSingleLine(true);
        if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(value);
        parent.addView(e);
        return e;
    }
    private AlertDialog form(String title, View body, Runnable save) {
        ScrollView s = new ScrollView(this);
        s.addView(body);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(s)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try { save.run(); d.dismiss(); }
            catch (Exception e) { toast("Please check the values"); }
        });
        return d;
    }
    private void confirm(String question, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(question)
                .setPositiveButton("Yes", (d, w) -> yes.run())
                .setNegativeButton("No", null).show();
    }
    private void watch(EditText e, Runnable r) {
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { r.run(); }
        });
    }
    private static String plain(long paisa) { return paisa == 0 ? "" : BigDecimal.valueOf(paisa, 2).toPlainString(); }
    private static long moneyOr0(EditText e) {
        try { return Math.max(0, Receipt.parseMoney(e.getText().toString())); }
        catch (Exception x) { return 0; }
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
