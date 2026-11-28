package com.eventdrop.services;

import com.eventdrop.utils.Utils;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

/** Printable A4 "scan to share" poster and A6 table cards (4 per A4 sheet) rendered with OpenHTMLtoPDF. */
public final class PosterService {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy");

    private PosterService() {}

    public static byte[] poster(EventBundle b, String layout) throws Exception {
        String color = b.event().getStringValueOrIfNull("theme_color", "#7c3aed");
        String qr = "data:image/png;base64," + Base64.getEncoder().encodeToString(QRService.png(b.uploadUrl(), 900, null));
        String title = Utils.htmlEscape(b.title());
        String venue = Utils.htmlEscape(b.event().getStringValueOrIfNull("venue", ""));
        LocalDateTime starts = Utils.parseDateTime(b.event().get("starts_at"));
        String date = starts == null ? "" : starts.format(DATE);
        String code = Utils.htmlEscape(b.event().getStringValue("event_code"));
        String url = Utils.htmlEscape(b.uploadUrl());

        String html = "cards".equalsIgnoreCase(layout) ? cards(color, qr, title, code) : a4(color, qr, title, venue, date, code, url);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfRendererBuilder builder = new PdfRendererBuilder();
        builder.useFastMode();
        builder.withHtmlContent(html, null);
        builder.toStream(out);
        builder.run();
        return out.toByteArray();
    }

    private static String a4(String color, String qr, String title, String venue, String date, String code, String url) {
        return """
                <html><head><style>
                  @page { size: A4; margin: 0; }
                  body { margin: 0; font-family: Helvetica, Arial, sans-serif; color: #111; }
                  .band { background: %1$s; color: #fff; padding: 22mm 18mm 16mm 18mm; text-align: center; }
                  .kicker { font-size: 13pt; letter-spacing: 3pt; text-transform: uppercase; opacity: .85; }
                  h1 { font-size: 34pt; margin: 6mm 0 3mm 0; line-height: 1.1; }
                  .meta { font-size: 13pt; opacity: .9; }
                  .qr { text-align: center; margin-top: 14mm; }
                  .qr img { width: 115mm; height: 115mm; border: 2mm solid %1$s; border-radius: 4mm; padding: 2mm; }
                  .steps { text-align: center; font-size: 15pt; margin-top: 8mm; }
                  .steps b { color: %1$s; }
                  .foot { position: absolute; bottom: 14mm; width: 100%%; text-align: center; font-size: 10pt; color: #555; }
                  .code { font-size: 12pt; color: #111; letter-spacing: 2pt; }
                </style></head><body>
                  <div class="band">
                    <div class="kicker">Share your photos &amp; videos</div>
                    <h1>%2$s</h1>
                    <div class="meta">%3$s%4$s</div>
                  </div>
                  <div class="qr"><img src="%5$s"/></div>
                  <div class="steps"><b>1.</b> Open your camera &#160; <b>2.</b> Scan the code &#160; <b>3.</b> Upload</div>
                  <div class="steps" style="font-size:11pt;color:#555;margin-top:3mm">No app needed. Works on any phone.</div>
                  <div class="foot">
                    <div class="code">Event code: %6$s</div>
                    <div>%7$s</div>
                  </div>
                </body></html>""".formatted(color, title, venue, venue.isEmpty() || date.isEmpty() ? date : " &#183; " + date, qr, code, url);
    }

    private static String cards(String color, String qr, String title, String code) {
        String card = """
                <td class="card">
                  <div class="t">%s</div>
                  <img src="%s"/>
                  <div class="s">Scan to share your photos &amp; videos</div>
                  <div class="c">Code: %s</div>
                </td>""".formatted(title, qr, code);
        return """
                <html><head><style>
                  @page { size: A4; margin: 6mm; }
                  body { margin: 0; font-family: Helvetica, Arial, sans-serif; }
                  table { width: 100%%; border-collapse: collapse; }
                  .card { width: 50%%; height: 140mm; text-align: center; vertical-align: middle; border: 0.3mm dashed #bbb; }
                  .t { font-size: 16pt; font-weight: bold; color: %s; margin: 0 6mm 4mm 6mm; }
                  img { width: 70mm; height: 70mm; }
                  .s { font-size: 11pt; margin-top: 3mm; }
                  .c { font-size: 9pt; color: #666; margin-top: 2mm; letter-spacing: 1pt; }
                </style></head><body>
                  <table><tr>%s%s</tr><tr>%s%s</tr></table>
                </body></html>""".formatted(color, card, card, card, card);
    }
}
