package com.wholesale.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Receipt, QR and report maths/text. No Android classes, so it is testable. */
public class Receipt {
    public static final int WIDTH = 48;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public static class Line {
        public long productId;
        public String name, unit;
        public BigDecimal qty, percent; // percent = discount on this line
        public long price, cost;        // paisa per unit; cost -1 = not known
        public Line(long productId, String name, String unit, BigDecimal qty, long price, long cost, BigDecimal percent) {
            this.productId = productId; this.name = name; this.unit = unit; this.qty = qty;
            this.price = price; this.cost = cost; this.percent = percent;
        }
        public long total() {
            return round(qty.multiply(BigDecimal.valueOf(price)).multiply(HUNDRED.subtract(percent)).divide(HUNDRED));
        }
        public long costTotal() { return cost < 0 ? 0 : round(qty.multiply(BigDecimal.valueOf(cost))); }
    }

    public static class Bill {
        public long number, discount, paid, time;
        public String no = "", date = "", customer = "", shopName = "", phone = "";
        public List<Line> lines = new ArrayList<>();
        public long subtotal() { long s = 0; for (Line l : lines) s += l.total(); return s; }
        public long total() { return Math.max(0, subtotal() - discount); }
    }

    public static class Report {
        public int bills;
        public long sales, cost, profit, unknownSales;
        public void add(Bill b) {
            bills++;
            sales += b.total();
            long unknown = 0, known = 0;
            for (Line l : b.lines) {
                if (l.cost < 0) unknown += l.total();
                else known += l.costTotal();
            }
            // share of the bill discount that belongs to items with no cost
            long sub = b.subtotal();
            long unknownNet = sub == 0 ? 0 : round(BigDecimal.valueOf(unknown).multiply(BigDecimal.valueOf(b.total()))
                    .divide(BigDecimal.valueOf(sub), 0, RoundingMode.HALF_UP));
            cost += known;
            unknownSales += unknownNet;
            profit += b.total() - unknownNet - known;
        }
    }

    static long round(BigDecimal v) { return v.setScale(0, RoundingMode.HALF_UP).longValueExact(); }

    public static String money(long paisa) {
        return String.format(java.util.Locale.US, "%,.2f", BigDecimal.valueOf(paisa, 2));
    }

    public static long parseMoney(String s) {
        if (s.trim().isEmpty()) return 0;
        return round(new BigDecimal(s.trim().replace(",", "")).movePointRight(2));
    }

    public static String number(BigDecimal n) { return n.stripTrailingZeros().toPlainString(); }

    static String pair(String left, String right) {
        int gap = WIDTH - left.length() - right.length();
        if (gap < 1) return left + "\n" + pad(WIDTH - right.length()) + right + "\n";
        return left + pad(gap) + right + "\n";
    }

    static String pad(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(' '); return b.toString(); }

    static String wrap(String s) {
        StringBuilder b = new StringBuilder();
        while (s.length() > WIDTH) {
            int cut = s.lastIndexOf(' ', WIDTH);
            if (cut <= 0) cut = WIDTH;
            b.append(s, 0, cut).append('\n');
            s = s.substring(cut).trim();
        }
        return b.append(s).append('\n').toString();
    }

    static String center(String s) {
        StringBuilder b = new StringBuilder();
        for (String row : wrap(s).split("\n")) b.append(pad((WIDTH - row.length()) / 2)).append(row).append('\n');
        return b.toString();
    }

    static String rule() { return pad(WIDTH).replace(' ', '-') + "\n"; }

    public static String format(Bill bill, String shop, String address, String phone, String footer) {
        StringBuilder b = new StringBuilder();
        b.append(center(shop));
        if (!address.isEmpty()) b.append(center(address));
        if (!phone.isEmpty()) b.append(center("Ph: " + phone));
        b.append(rule()).append(pair("Bill #" + bill.no, bill.date));
        if (!bill.customer.isEmpty()) b.append(wrap("Customer: " + bill.customer));
        if (!bill.shopName.isEmpty()) b.append(wrap("Shop: " + bill.shopName));
        if (!bill.phone.isEmpty()) b.append(wrap("Phone: " + bill.phone));
        b.append(rule()).append(pair("Item / Qty x Rate", "Amount")).append(rule());
        for (Line l : bill.lines) {
            b.append(wrap(l.name));
            String off = l.percent.signum() > 0 ? " -" + number(l.percent) + "%" : "";
            b.append(pair("  " + number(l.qty) + " " + l.unit + " x " + money(l.price) + off, money(l.total())));
        }
        b.append(rule()).append(pair("Subtotal", money(bill.subtotal())));
        if (bill.discount > 0) b.append(pair("Discount", "-" + money(bill.discount)));
        b.append(pair("TOTAL Rs", money(bill.total())));
        b.append(pair("Paid", money(bill.paid)));
        long due = bill.total() - bill.paid;
        b.append(pair(due >= 0 ? "Balance due" : "Change", money(Math.abs(due))));
        b.append(rule());
        if (!footer.isEmpty()) b.append(center(footer));
        return b.toString();
    }

    static int bytes(String s) { return s.getBytes(StandardCharsets.UTF_8).length; }

    /** Text stored inside the QR code. Kept under ~900 bytes so phones can scan the print. */
    public static String qr(Bill bill, String shop, String message) {
        if (message.length() > 200) message = message.substring(0, 200);
        String head = shop + "\nBill #" + bill.no + "  " + bill.date + "\n";
        String tail = "TOTAL Rs " + money(bill.total()) + "\nPaid " + money(bill.paid)
                + (message.isEmpty() ? "" : "\n" + message);
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < bill.lines.size(); i++) {
            Line l = bill.lines.get(i);
            String row = l.name + " " + number(l.qty) + "x" + money(l.price) + "=" + money(l.total()) + "\n";
            if (bytes(head + items + row + tail) > 880) {
                items.append("+").append(bill.lines.size() - i).append(" more items\n");
                break;
            }
            items.append(row);
        }
        return head + items + tail;
    }

    public static String report(Report r, String shop, String from, String to) {
        StringBuilder b = new StringBuilder();
        b.append(center(shop)).append(center("SALES AND PROFIT")).append(center(from + " to " + to)).append(rule());
        b.append(pair("Bills", "" + r.bills));
        b.append(pair("Total sales Rs", money(r.sales)));
        b.append(pair("Cost of goods", money(r.cost)));
        b.append(pair("PROFIT", money(r.profit)));
        if (r.unknownSales > 0) b.append(pair("Sales without cost (not in profit)", money(r.unknownSales)));
        b.append(rule());
        return b.toString();
    }
}
