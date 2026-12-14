import JSZip from './vendor/jszip.js';
function escapeText(s: unknown) {
  return String(s ?? '')
    .replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/g, '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;');
}
export async function sheet(rows: unknown[][]) {
  const z = new JSZip();
  const rel = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
  const book = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';
  function link(type: string, target: string) {
    return (
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="' +
      rel +
      '/' +
      type +
      '" Target="' +
      target +
      '"/></Relationships>'
    );
  }
  z.file(
    '[Content_Types].xml',
    '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>',
  );
  z.file('_rels/.rels', link('officeDocument', 'xl/workbook.xml'));
  z.file(
    'xl/workbook.xml',
    '<workbook xmlns="' +
      book +
      '" xmlns:r="' +
      rel +
      '"><sheets><sheet name="座位名单" sheetId="1" r:id="rId1"/></sheets></workbook>',
  );
  z.file('xl/_rels/workbook.xml.rels', link('worksheet', 'worksheets/sheet1.xml'));
  z.file(
    'xl/worksheets/sheet1.xml',
    '<worksheet xmlns="' +
      book +
      '"><cols><col min="1" max="4" width="22" customWidth="1"/></cols><sheetData>' +
      rows
        .map(
          (r, i) =>
            '<row r="' +
            (i + 1) +
            '">' +
            r
              .map(
                (x, j) =>
                  '<c r="' +
                  String.fromCharCode(65 + j) +
                  (i + 1) +
                  '" t="inlineStr"><is><t>' +
                  escapeText(x) +
                  '</t></is></c>',
              )
              .join('') +
            '</row>',
        )
        .join('') +
      '</sheetData></worksheet>',
  );
  return z.generateAsync({
    type: 'blob',
    mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  });
}
