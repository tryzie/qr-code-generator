package com.eventdrop.services;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageConfig;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.io.ByteArrayOutputStream;
import java.util.Map;

/** QR generation with ZXing. Error correction M + quiet zone 2 scans well from printed posters and screens. */
public final class QRService {
    private QRService() {}

    private static BitMatrix matrix(String text, int size) throws Exception {
        return new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size,
                Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                        EncodeHintType.MARGIN, 2,
                        EncodeHintType.CHARACTER_SET, "UTF-8"));
    }

    public static byte[] png(String text, int size, String darkHex) throws Exception {
        size = Math.max(128, Math.min(size, 2048));
        int dark = darkHex == null ? 0xFF000000 : 0xFF000000 | Integer.parseInt(darkHex.substring(1), 16);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(matrix(text, size), "PNG", out, new MatrixToImageConfig(dark, 0xFFFFFFFF));
        return out.toByteArray();
    }

    /** Resolution-independent SVG, one rect per dark module (merged per row run). */
    public static String svg(String text, String darkHex) throws Exception {
        BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 2));
        int w = m.getWidth(), h = m.getHeight();
        StringBuilder sb = new StringBuilder();
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ").append(w).append(' ').append(h)
                .append("\" shape-rendering=\"crispEdges\"><rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path fill=\"")
                .append(darkHex == null ? "#000" : darkHex).append("\" d=\"");
        for (int y = 0; y < h; y++) {
            int x = 0;
            while (x < w) {
                if (!m.get(x, y)) { x++; continue; }
                int start = x;
                while (x < w && m.get(x, y)) x++;
                sb.append('M').append(start).append(',').append(y).append('h').append(x - start).append("v1h-").append(x - start).append('z');
            }
        }
        sb.append("\"/></svg>");
        return sb.toString();
    }
}
