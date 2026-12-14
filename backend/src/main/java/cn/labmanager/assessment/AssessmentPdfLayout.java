package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import java.io.*;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

final class AssessmentPdfLayout implements Closeable {
  private static final float MARGIN = 43;
  private static final float WIDTH = PDRectangle.A4.getWidth() - MARGIN * 2;
  private static final float BOTTOM = 52;
  private static final float BODY_SIZE = 11;
  private static final float LEADING = 17;
  private static final long MAX_IMAGE_BYTES = 24L * 1024 * 1024;
  private record Glyph(String text, float width) {}
  private final PDDocument document = new PDDocument();
  private final PDType0Font font;
  private final AssessmentMediaService media;
  private final Map<Integer, Glyph> metrics = new HashMap<>();
  private final Map<String, PDImageXObject> images = new HashMap<>();
  private PDPageContentStream canvas;
  private float cursor;
  private long imageBytes;

  AssessmentPdfLayout(AssessmentMediaService media) throws IOException {
    this.media = media;
    try (InputStream source = AssessmentPdfLayout.class.getResourceAsStream("/assessment-pdf/NotoSansSC-Regular.ttf")) {
      if (source == null) throw new IOException("Missing PDF font");
      font = PDType0Font.load(document, source);
    } catch (IOException | RuntimeException failure) {
      document.close();
      throw failure;
    }
  }

  void heading(String title, String kind) throws IOException {
    text(title, 22, 0);
    text(kind, 11, 0);
    space(4);
    rule();
  }

  void paragraph(String text) throws IOException {
    text(text, BODY_SIZE, 0);
  }

  void question(String label, String prompt, String imageUrl) throws IOException {
    // Keep short questions together; allow a long prompt or an answer explanation to flow across pages.
    int lines = wrap(prompt, BODY_SIZE, WIDTH).size();
    ensure(Math.min(lines * LEADING, LEADING * 5) + 42 + (imageUrl.isBlank() ? 0 : 140));
    text(label, 12, 0);
    paragraph(prompt);
  }

  void space(float amount) { cursor -= amount; }

  void rule() throws IOException {
    ensure(10);
    canvas.setStrokingColor(0.73f, 0.73f, 0.71f);
    canvas.moveTo(MARGIN, cursor);
    canvas.lineTo(MARGIN + WIDTH, cursor);
    canvas.stroke();
    space(10);
  }

  void option(String content, String image) throws IOException {
    text(content, BODY_SIZE, 13);
    if (!image.isBlank()) image(image, 100, List.of());
  }

  void image(String url, float maxHeight, List<DiagramPlacement.Slot> slots) throws IOException {
    if (!media.available(url)) { paragraph("［原图片文件缺失］"); return; }
    var cached = images.get(url);
    if (cached == null) {
      byte[] bytes = media.read(url.substring(url.lastIndexOf('/') + 1));
      imageBytes += bytes.length;
      if (imageBytes > MAX_IMAGE_BYTES)
        throw new BusinessException("试卷图片总量过大，请压缩图片后重新导出");
      cached = PDImageXObject.createFromByteArray(document, bytes, "question-image");
      images.put(url, cached);
    }
    float scale = Math.min(WIDTH / cached.getWidth(), maxHeight / cached.getHeight());
    float width = scale * cached.getWidth(), height = scale * cached.getHeight();
    ensure(height + 12);
    float x = MARGIN + (WIDTH - width) / 2, y = cursor - height;
    canvas.drawImage(cached, x, y, width, height);
    for (int index = 0; index < slots.size(); index++) {
      var slot = slots.get(index);
      float slotX = x + slot.x() * width / 10_000f;
      float slotY = y + (10_000 - slot.y() - slot.height()) * height / 10_000f;
      float slotW = slot.width() * width / 10_000f;
      float slotH = slot.height() * height / 10_000f;
      canvas.setNonStrokingColor(1f, 1f, 1f);
      canvas.addRect(slotX, slotY, slotW, slotH);
      canvas.fill();
      canvas.setStrokingColor(0.28f);
      canvas.addRect(slotX, slotY, slotW, slotH);
      canvas.stroke();
      float labelSize = Math.min(9, Math.min(slotH - 2, slotW / 2));
      if (labelSize >= 4)
        write(Integer.toString(index + 1), labelSize, slotX + 1, slotY + (slotH - labelSize) / 2 + 1);
    }
    cursor = y - 10;
  }

  private void text(String value, float size, float inset) throws IOException {
    for (var line : wrap(value, size, WIDTH - inset)) {
      ensure(size + 6);
      write(line, size, MARGIN + inset, cursor - size);
      space(size + 6);
    }
  }

  private List<String> wrap(String value, float size, float width) throws IOException {
    var lines = new ArrayList<String>();
    for (String paragraph : value.replace("\r", "").replace("\t", "    ").split("\n", -1)) {
      var line = new StringBuilder();
      float used = 0;
      for (int offset = 0; offset < paragraph.length(); ) {
        int point = paragraph.codePointAt(offset);
        offset += Character.charCount(point);
        if (Character.isISOControl(point)) continue;
        var glyph = glyph(point);
        float nextWidth = glyph.width() * size / 1000;
        if (used + nextWidth > width && line.length() > 0) {
          lines.add(line.toString());
          line.setLength(0);
          used = 0;
        }
        line.append(glyph.text());
        used += nextWidth;
      }
      lines.add(line.toString());
    }
    return lines;
  }

  private Glyph glyph(int point) throws IOException {
    var found = metrics.get(point);
    if (found != null) return found;
    String character = Character.toString(point);
    try {
      found = new Glyph(character, font.getStringWidth(character));
    } catch (IllegalArgumentException missing) {
      found = new Glyph("□", font.getStringWidth("□"));
    }
    metrics.put(point, found);
    return found;
  }

  private void write(String text, float size, float x, float y) throws IOException {
    if (text.isEmpty()) return;
    canvas.beginText();
    canvas.setNonStrokingColor(0.1f);
    canvas.setFont(font, size);
    canvas.newLineAtOffset(x, y);
    canvas.showText(text);
    canvas.endText();
  }

  private void ensure(float height) throws IOException {
    if (canvas != null && cursor - height >= BOTTOM) return;
    finishPage();
    var page = new PDPage(PDRectangle.A4);
    document.addPage(page);
    canvas = new PDPageContentStream(document, page);
    cursor = PDRectangle.A4.getHeight() - MARGIN;
  }

  private void finishPage() throws IOException {
    if (canvas == null) return;
    write("青禾书语  /  " + document.getNumberOfPages(), 9, MARGIN, 30);
    canvas.close();
    canvas = null;
  }

  byte[] bytes(String title) throws IOException {
    finishPage();
    document.getDocumentInformation().setTitle(title);
    try (var out = new ByteArrayOutputStream()) {
      document.save(out);
      return out.toByteArray();
    }
  }

  @Override public void close() throws IOException {
    try { if (canvas != null) canvas.close(); } finally { document.close(); }
  }
}
