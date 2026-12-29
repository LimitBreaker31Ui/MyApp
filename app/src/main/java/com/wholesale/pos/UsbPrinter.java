package com.wholesale.pos;

import android.hardware.usb.*;
import java.io.IOException;

/** Sends ESC/POS bytes to the first USB printer-class device. */
public class UsbPrinter {
    public static UsbDevice find(UsbManager m) {
        for (UsbDevice d : m.getDeviceList().values())
            if (printerInterface(d) != null) return d;
        return null;
    }

    static UsbInterface printerInterface(UsbDevice d) {
        for (int i = 0; i < d.getInterfaceCount(); i++)
            if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_PRINTER) return d.getInterface(i);
        return null;
    }

    public static void print(UsbManager m, UsbDevice d, byte[] data) throws IOException {
        UsbInterface face = printerInterface(d);
        UsbEndpoint ep = null;
        for (int i = 0; face != null && i < face.getEndpointCount(); i++) {
            UsbEndpoint e = face.getEndpoint(i);
            if (e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK && e.getDirection() == UsbConstants.USB_DIR_OUT) ep = e;
        }
        if (ep == null) throw new IOException("This USB device is not a supported printer");
        UsbDeviceConnection c = m.openDevice(d);
        if (c == null) throw new IOException("Could not open the printer");
        try {
            if (!c.claimInterface(face, true)) throw new IOException("Printer is busy");
            int sent = 0;
            while (sent < data.length) {
                int n = c.bulkTransfer(ep, data, sent, Math.min(4096, data.length - sent), 10000);
                if (n <= 0) throw new IOException("Printing stopped. Check paper, power and cable");
                sent += n;
            }
            c.releaseInterface(face);
        } finally {
            c.close();
        }
    }
}
