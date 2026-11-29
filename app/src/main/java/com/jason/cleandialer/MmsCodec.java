package com.jason.cleandialer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes MMS messages in the binary format used on the network (OMA MMS 1.2 / WAP WSP).
 * Pure Java on purpose: no Android classes, so it can be tested on a normal computer.
 */
public final class MmsCodec {

    private MmsCodec() {}

    private static final Charset UTF8 = Charset.forName("UTF-8");

    // Header field codes
    private static final int H_BCC = 0x81, H_CC = 0x82, H_CONTENT_LOCATION = 0x83, H_CONTENT_TYPE = 0x84,
            H_DATE = 0x85, H_DELIVERY_REPORT = 0x86, H_FROM = 0x89, H_MESSAGE_CLASS = 0x8A,
            H_MESSAGE_TYPE = 0x8C, H_VERSION = 0x8D, H_MESSAGE_SIZE = 0x8E, H_PRIORITY = 0x8F,
            H_READ_REPLY = 0x90, H_REPORT_ALLOWED = 0x91, H_RESPONSE_STATUS = 0x92, H_STATUS = 0x95,
            H_SUBJECT = 0x96, H_TO = 0x97, H_TRANSACTION_ID = 0x98;

    public static final int TYPE_SEND_REQ = 0x80;
    public static final int TYPE_NOTIFICATION_IND = 0x82;
    public static final int TYPE_NOTIFYRESP_IND = 0x83;
    public static final int TYPE_RETRIEVE_CONF = 0x84;

    /** One piece of a message: text, a picture, a file. */
    public static final class Part {
        public String contentType;
        public String name;        // file name (Content-Location)
        public String contentId;   // without the < >
        public String charset;     // for text parts, e.g. "utf-8"
        public byte[] data;

        public Part() {}

        public Part(String contentType, String name, String contentId, byte[] data) {
            this.contentType = contentType;
            this.name = name;
            this.contentId = contentId;
            this.data = data;
        }

        public boolean isText() { return contentType != null && contentType.toLowerCase().startsWith("text/plain"); }
        public boolean isSmil() { return contentType != null && contentType.toLowerCase().startsWith("application/smil"); }
    }

    public static final class Notification {
        public int messageType;
        public String transactionId;
        public String contentLocation;
        public String from;
        public long size;
    }

    public static final class Retrieved {
        public int messageType;
        public String transactionId;
        public String from;
        public List<String> to = new ArrayList<String>();
        public String subject;
        public long dateSec;
        public List<Part> parts = new ArrayList<Part>();
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    private static void text(ByteArrayOutputStream out, String s) {
        byte[] b = s.getBytes(UTF8);
        out.write(b, 0, b.length);
        out.write(0);
    }

    private static void uintvar(ByteArrayOutputStream out, int value) {
        int[] parts = new int[5];
        int n = 0;
        do {
            parts[n++] = value & 0x7F;
            value >>>= 7;
        } while (value != 0);
        for (int i = n - 1; i >= 0; i--) {
            out.write(i == 0 ? parts[i] : (parts[i] | 0x80));
        }
    }

    private static void valueLength(ByteArrayOutputStream out, int len) {
        if (len <= 30) {
            out.write(len);
        } else {
            out.write(31);
            uintvar(out, len);
        }
    }

    private static void longInteger(ByteArrayOutputStream out, long v) {
        int bytes = 1;
        while (bytes < 8 && (v >>> (8 * bytes)) != 0) bytes++;
        out.write(bytes);
        for (int i = bytes - 1; i >= 0; i--) out.write((int) ((v >>> (8 * i)) & 0xFF));
    }

    private static final String[] WELL_KNOWN = {
            "*/*", "text/*", "text/html", "text/plain", "text/x-hdml", "text/x-ttml", "text/x-vCalendar",
            "text/x-vCard", "text/vnd.wap.wml", "text/vnd.wap.wmlscript", "text/vnd.wap.wta-event",
            "multipart/*", "multipart/mixed", "multipart/form-data", "multipart/byteranges",
            "multipart/alternative", "application/*", "application/java-vm",
            "application/x-www-form-urlencoded", "application/x-hdmlc", "application/vnd.wap.wmlc",
            "application/vnd.wap.wmlscriptc", "application/vnd.wap.wta-eventc", "application/vnd.wap.uaprof",
            "application/vnd.wap.wtls-ca-certificate", "application/vnd.wap.wtls-user-certificate",
            "application/x-x509-ca-cert", "application/x-x509-user-cert", "image/*", "image/gif",
            "image/jpeg", "image/tiff", "image/png", "image/vnd.wap.wbmp", "application/vnd.wap.multipart.*",
            "application/vnd.wap.multipart.mixed", "application/vnd.wap.multipart.form-data",
            "application/vnd.wap.multipart.byteranges", "application/vnd.wap.multipart.alternative",
            "application/xml", "text/xml", "application/vnd.wap.wbxml", "application/x-x968-cross-cert-request",
            "application/x-x968-ca-cert", "application/x-x968-user-cert", "text/vnd.wap.si",
            "application/vnd.wap.sic", "text/vnd.wap.sl", "application/vnd.wap.slc", "text/vnd.wap.co",
            "application/vnd.wap.coc", "application/vnd.wap.multipart.related", "application/vnd.wap.sia",
            "text/vnd.wap.connectivity-xml", "application/vnd.wap.connectivity-wbxml",
            "application/pkcs7-mime", "application/vnd.wap.hashed-certificate",
            "application/vnd.wap.signed-certificate", "application/vnd.wap.cert-response",
            "application/xhtml+xml", "application/wml+xml", "text/css", "application/vnd.wap.mms-message",
            "application/vnd.wap.rollover-certificate", "application/vnd.wap.locc+wbxml",
            "application/vnd.wap.loc+xml", "application/vnd.syncml.dm+wbxml", "application/vnd.syncml.dm+xml",
            "application/vnd.syncml.notification", "application/vnd.wap.xhtml+xml", "application/vnd.wv.csp.cir",
            "application/vnd.oma.dd+xml", "application/vnd.oma.drm.message", "application/vnd.oma.drm.content",
            "application/vnd.oma.drm.rights+xml", "application/vnd.oma.drm.rights+wbxml"
    };

    private static int wellKnownIndex(String type) {
        if (type == null) return -1;
        String t = type.toLowerCase();
        for (int i = 0; i < WELL_KNOWN.length; i++) {
            if (WELL_KNOWN[i].equals(t)) return i;
        }
        return -1;
    }

    private static byte[] partHeaders(Part p) {
        ByteArrayOutputStream h = new ByteArrayOutputStream();
        String ct = p.contentType == null ? "application/octet-stream" : p.contentType;
        int wk = wellKnownIndex(ct);
        if (p.isText() && p.charset != null) {
            // Value-length, text/plain, charset parameter = UTF-8 (MIBenum 106)
            h.write(3);
            h.write(0x80 | 3);
            h.write(0x81);
            h.write(0x80 | 106);
        } else if (wk >= 0) {
            h.write(0x80 | wk);
        } else {
            text(h, ct);
        }
        if (p.name != null) {
            h.write(0x8E); // Content-Location
            text(h, p.name);
        }
        if (p.contentId != null) {
            h.write(0xC0); // Content-ID
            h.write(0x22);
            byte[] id = ("<" + p.contentId + ">").getBytes(UTF8);
            h.write(id, 0, id.length);
            h.write(0);
        }
        return h.toByteArray();
    }

    /** Builds the SMIL "slide show" that tells the receiving phone how to lay out the parts. */
    public static String smilFor(List<Part> parts) {
        StringBuilder s = new StringBuilder();
        s.append("<smil><head><layout><root-layout/>");
        s.append("<region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\"/>");
        s.append("<region id=\"Text\" fit=\"meet\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/>");
        s.append("</layout></head><body>");
        Part text = null;
        List<Part> media = new ArrayList<Part>();
        for (Part p : parts) {
            if (p.isSmil()) continue;
            if (p.isText() && text == null) text = p; else if (!p.isText()) media.add(p);
        }
        if (media.isEmpty()) {
            if (text != null) {
                s.append("<par dur=\"5000ms\"><text src=\"").append(esc(text.name)).append("\" region=\"Text\"/></par>");
            }
        } else {
            boolean first = true;
            for (Part p : media) {
                s.append("<par dur=\"5000ms\">");
                String ct = p.contentType == null ? "" : p.contentType.toLowerCase();
                if (ct.startsWith("image/")) {
                    s.append("<img src=\"").append(esc(p.name)).append("\" region=\"Image\"/>");
                } else if (ct.startsWith("audio/")) {
                    s.append("<audio src=\"").append(esc(p.name)).append("\"/>");
                } else if (ct.startsWith("video/")) {
                    s.append("<video src=\"").append(esc(p.name)).append("\" region=\"Image\"/>");
                } else {
                    s.append("<ref src=\"").append(esc(p.name)).append("\"/>");
                }
                if (first && text != null) {
                    s.append("<text src=\"").append(esc(text.name)).append("\" region=\"Text\"/>");
                }
                first = false;
                s.append("</par>");
            }
        }
        s.append("</body></smil>");
        return s.toString();
    }

    private static String esc(String v) {
        return v == null ? "" : v.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;");
    }

    /**
     * Builds an "m-send-req": the message handed to the phone's MMS service for sending.
     * [parts] are the text and attachments; the SMIL layout part is added here.
     */
    public static byte[] buildSendReq(String transactionId, String toAddress, long dateSec, List<Part> parts) {
        List<Part> all = new ArrayList<Part>();
        Part smil = new Part("application/smil", "smil.xml", "smil", smilFor(parts).getBytes(UTF8));
        all.add(smil);
        for (Part p : parts) if (!p.isSmil()) all.add(p);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(H_MESSAGE_TYPE);
        out.write(TYPE_SEND_REQ);
        out.write(H_TRANSACTION_ID);
        text(out, transactionId);
        out.write(H_VERSION);
        out.write(0x92); // MMS 1.2
        out.write(H_DATE);
        longInteger(out, dateSec);
        out.write(H_FROM);
        out.write(1);
        out.write(0x81); // insert-address-token: the network fills in my number
        out.write(H_TO);
        boolean isNumber = true;
        for (int i = 0; i < toAddress.length(); i++) {
            char c = toAddress.charAt(i);
            if (!(Character.isDigit(c) || c == '+' || c == ' ' || c == '-' || c == '(' || c == ')')) isNumber = false;
        }
        String to = toAddress.replaceAll("[ \\-()]", "");
        text(out, isNumber ? to + "/TYPE=PLMN" : toAddress);
        out.write(H_MESSAGE_CLASS);
        out.write(0x80); // personal
        out.write(H_PRIORITY);
        out.write(0x81); // normal
        out.write(H_READ_REPLY);
        out.write(0x81); // no
        out.write(H_DELIVERY_REPORT);
        out.write(0x81); // no

        // Content-Type must be the last header: multipart/related with the SMIL part as the start part
        ByteArrayOutputStream ct = new ByteArrayOutputStream();
        ct.write(0x80 | 0x33); // application/vnd.wap.multipart.related
        ct.write(0x89);        // type parameter
        text(ct, "application/smil");
        ct.write(0x99);        // start parameter
        text(ct, "<smil>");
        out.write(H_CONTENT_TYPE);
        valueLength(out, ct.size());
        byte[] ctb = ct.toByteArray();
        out.write(ctb, 0, ctb.length);

        // Body
        uintvar(out, all.size());
        for (Part p : all) {
            byte[] h = partHeaders(p);
            byte[] d = p.data == null ? new byte[0] : p.data;
            uintvar(out, h.length);
            uintvar(out, d.length);
            out.write(h, 0, h.length);
            out.write(d, 0, d.length);
        }
        return out.toByteArray();
    }

    /** "m-notifyresp-ind": tells the network that the message was received (or deferred). */
    public static byte[] buildNotifyResp(String transactionId, boolean retrieved) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(H_MESSAGE_TYPE);
        out.write(TYPE_NOTIFYRESP_IND);
        out.write(H_TRANSACTION_ID);
        text(out, transactionId);
        out.write(H_VERSION);
        out.write(0x92);
        out.write(H_STATUS);
        out.write(retrieved ? 0x81 : 0x83); // retrieved / deferred
        out.write(H_REPORT_ALLOWED);
        out.write(0x81); // no: do not send a "read" report
        return out.toByteArray();
    }

    // -----------------------------------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------------------------------

    private static final class Reader {
        final byte[] b;
        int p;
        int end;

        Reader(byte[] b) { this.b = b; this.p = 0; this.end = b.length; }

        boolean more() { return p < end; }

        int peek() {
            if (p >= end) throw new IllegalStateException("end of data");
            return b[p] & 0xFF;
        }

        int u8() {
            if (p >= end) throw new IllegalStateException("end of data");
            return b[p++] & 0xFF;
        }

        int uintvar() {
            int v = 0;
            for (int i = 0; i < 5; i++) {
                int c = u8();
                v = (v << 7) | (c & 0x7F);
                if ((c & 0x80) == 0) return v;
            }
            throw new IllegalStateException("bad uintvar");
        }

        int valueLength() {
            int c = u8();
            if (c <= 30) return c;
            if (c == 31) return uintvar();
            throw new IllegalStateException("bad value length");
        }

        String text() {
            if (p < end && (b[p] & 0xFF) == 0x7F) p++;
            int start = p;
            while (p < end && b[p] != 0) p++;
            String s = new String(b, start, p - start, UTF8);
            if (p < end) p++; // the 0 terminator
            return s;
        }

        long longInt() {
            int c = u8();
            if (c >= 0x80) return c & 0x7F;
            if (c > 30) throw new IllegalStateException("bad long integer");
            long v = 0;
            for (int i = 0; i < c; i++) v = (v << 8) | u8();
            return v;
        }

        /** Skips any header value without caring what it is. */
        void skipValue() {
            int c = peek();
            if (c >= 0x80) {
                p++;
            } else if (c <= 30) {
                int len = u8();
                p += len;
            } else if (c == 31) {
                p++;
                int len = uintvar();
                p += len;
            } else {
                text();
            }
        }

        /** Text string, or Value-length + charset + text string. */
        String encodedString() {
            int c = peek();
            if (c <= 31) {
                int len = valueLength();
                int stop = p + len;
                int cs = peek();
                if (cs >= 0x80) p++; else if (cs <= 30) { int l = u8(); p += l; }
                String s = text();
                p = stop;
                return s;
            }
            return text();
        }
    }

    private static String wellKnownName(int index) {
        return index >= 0 && index < WELL_KNOWN.length ? WELL_KNOWN[index] : "application/octet-stream";
    }

    private static String stripType(String address) {
        if (address == null) return null;
        int i = address.indexOf("/TYPE=");
        return i >= 0 ? address.substring(0, i) : address;
    }

    private static String readFrom(Reader r) {
        int len = r.valueLength();
        int stop = r.p + len;
        String result = null;
        if (len > 0) {
            int token = r.u8();
            if (token == 0x80 && r.p < stop) result = stripType(r.encodedString());
        }
        r.p = stop;
        return result;
    }

    /** Reads a Content-Type value. Returns the media type; text charset is stored into [charsetOut][0]. */
    private static String readContentType(Reader r, String[] charsetOut, String[] nameOut) {
        int c = r.peek();
        if (c >= 0x80) {
            r.p++;
            return wellKnownName(c & 0x7F);
        }
        if (c > 31) {
            return r.text();
        }
        int len = r.valueLength();
        int stop = r.p + len;
        String media;
        int m = r.peek();
        if (m >= 0x80) {
            r.p++;
            media = wellKnownName(m & 0x7F);
        } else {
            media = r.text();
        }
        while (r.p < stop) {
            int code = r.u8();
            if (code == 0x81) { // charset
                int cs = r.peek();
                int mib;
                if (cs >= 0x80) { r.p++; mib = cs & 0x7F; } else { int l = r.u8(); long v = 0; for (int i = 0; i < l; i++) v = (v << 8) | r.u8(); mib = (int) v; }
                if (charsetOut != null) charsetOut[0] = charsetName(mib);
            } else if (code == 0x85 || code == 0x97) { // name
                String n = r.text();
                if (nameOut != null && nameOut[0] == null) nameOut[0] = n;
            } else {
                r.skipValue();
            }
        }
        r.p = stop;
        return media;
    }

    private static String charsetName(int mib) {
        switch (mib) {
            case 3: return "US-ASCII";
            case 4: return "ISO-8859-1";
            case 106: return "UTF-8";
            case 1015: return "UTF-16";
            case 1013: return "UTF-16BE";
            case 1014: return "UTF-16LE";
            default: return "UTF-8";
        }
    }

    /** Decodes the text of a text part. */
    public static String decodeText(Part p) {
        if (p.data == null) return "";
        String cs = p.charset == null ? "UTF-8" : p.charset;
        try {
            return new String(p.data, Charset.forName(cs));
        } catch (Exception e) {
            return new String(p.data, UTF8);
        }
    }

    /** Reads the notification that tells the phone a picture message is waiting at the network. */
    public static Notification parseNotification(byte[] pdu) {
        try {
            Reader r = new Reader(pdu);
            Notification n = new Notification();
            while (r.more()) {
                int code = r.u8();
                switch (code) {
                    case H_MESSAGE_TYPE: n.messageType = r.u8(); break;
                    case H_TRANSACTION_ID: n.transactionId = r.text(); break;
                    case H_CONTENT_LOCATION: n.contentLocation = r.text(); break;
                    case H_FROM: n.from = readFrom(r); break;
                    case H_MESSAGE_SIZE: n.size = r.longInt(); break;
                    case H_SUBJECT: r.encodedString(); break;
                    default: r.skipValue(); break;
                }
            }
            return n.messageType == TYPE_NOTIFICATION_IND && n.contentLocation != null ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Reads a downloaded picture message. Returns null if the data is not a readable message. */
    public static Retrieved parseRetrieveConf(byte[] pdu) {
        try {
            Reader r = new Reader(pdu);
            Retrieved m = new Retrieved();
            boolean gotType = false;
            while (r.more()) {
                int code = r.u8();
                if (code == H_CONTENT_TYPE) {
                    readContentType(r, null, null);
                    break;
                }
                switch (code) {
                    case H_MESSAGE_TYPE: m.messageType = r.u8(); gotType = true; break;
                    case H_TRANSACTION_ID: m.transactionId = r.text(); break;
                    case H_DATE: m.dateSec = r.longInt(); break;
                    case H_FROM: m.from = readFrom(r); break;
                    case H_TO: case H_CC: case H_BCC: {
                        String a = stripType(r.encodedString());
                        if (code == H_TO && a != null) m.to.add(a);
                        break;
                    }
                    case H_SUBJECT: m.subject = r.encodedString(); break;
                    default: r.skipValue(); break;
                }
            }
            if (!gotType || m.messageType != TYPE_RETRIEVE_CONF) return null;

            int count = r.uintvar();
            for (int i = 0; i < count; i++) {
                int headersLen = r.uintvar();
                int dataLen = r.uintvar();
                int headersStart = r.p;
                int headersEnd = headersStart + headersLen;
                int dataEnd = headersEnd + dataLen;
                if (dataEnd > r.b.length) break;

                Part part = new Part();
                String[] cs = new String[1];
                String[] nm = new String[1];
                Reader h = new Reader(r.b);
                h.p = headersStart;
                h.end = headersEnd;
                try {
                    part.contentType = readContentType(h, cs, nm);
                    part.charset = cs[0];
                    part.name = nm[0];
                    while (h.more()) {
                        int code = h.u8();
                        if (code == 0x8E) { // Content-Location
                            part.name = h.text();
                        } else if (code == 0xC0) { // Content-ID
                            String id = h.text();
                            if (id.startsWith("\"")) id = id.substring(1);
                            if (id.startsWith("<") && id.endsWith(">")) id = id.substring(1, id.length() - 1);
                            part.contentId = id;
                        } else if (code == 0xAE || code == 0xC5) { // Content-Disposition
                            int len = h.valueLength();
                            int stop = h.p + len;
                            if (h.p < stop) h.p++; // disposition token
                            while (h.p < stop) {
                                int pc = h.u8();
                                if (pc == 0x98 || pc == 0x86) {
                                    String fn = h.text();
                                    if (part.name == null) part.name = fn;
                                } else {
                                    h.skipValue();
                                }
                            }
                            h.p = stop;
                        } else {
                            h.skipValue();
                        }
                    }
                } catch (Exception ignored) {
                    // A header we cannot read is not worth losing the picture for.
                }
                if (part.contentType == null) part.contentType = "application/octet-stream";
                byte[] data = new byte[dataLen];
                System.arraycopy(r.b, headersEnd, data, 0, dataLen);
                part.data = data;
                m.parts.add(part);
                r.p = dataEnd;
            }
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    /** Reads the network's answer to a sent message. Returns the Response-Status code (0x80 = OK) or -1. */
    public static int parseSendConfStatus(byte[] pdu) {
        try {
            Reader r = new Reader(pdu);
            int type = -1;
            while (r.more()) {
                int code = r.u8();
                if (code == H_MESSAGE_TYPE) type = r.u8();
                else if (code == H_RESPONSE_STATUS) return type == 0x81 || type == -1 ? r.u8() : -1;
                else if (code == H_TRANSACTION_ID) r.text();
                else r.skipValue();
            }
        } catch (Exception e) {
            // not readable
        }
        return -1;
    }
}
