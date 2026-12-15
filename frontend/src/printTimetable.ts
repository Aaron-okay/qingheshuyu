export function printTimetable(table: HTMLTableElement, title: string, details: string) {
  const frame = document.createElement('iframe');
  frame.title = '课表打印预览';
  frame.setAttribute('aria-hidden', 'true');
  frame.style.cssText = 'position:fixed;left:-10000px;top:0;width:297mm;height:210mm;border:0';
  document.body.append(frame);
  const printWindow = frame.contentWindow;
  const printDocument = frame.contentDocument;
  if (!printWindow || !printDocument) {
    frame.remove();
    throw new Error('无法打开打印预览');
  }
  printDocument.title = title;
  printDocument.documentElement.lang = 'zh-CN';
  const style = printDocument.createElement('style');
  style.textContent = `
    @page { size: A4 landscape; margin: 8mm; }
    html, body { margin: 0; }
    body { color: #222; font: 11pt/1.3 "Microsoft YaHei", sans-serif; }
    main { width: 280mm; }
    h1 { margin: 0 0 2mm; font-size: 16pt; text-align: center; }
    p { margin: 0 0 4mm; text-align: center; }
    table { width: 100%; border-collapse: collapse; table-layout: fixed; }
    th, td { border: 1px solid #666; padding: 1.4mm 2mm; text-align: center; overflow-wrap: anywhere; }
    th:first-child { width: 29mm; }
    th { background: #f2f2f2; print-color-adjust: exact; }
    th small, td span, td strong { display: block; }
    .timetable-event + .timetable-event { border-top: 1px solid #aaa; margin-top: 1mm; padding-top: 1mm; }
  `;
  printDocument.head.append(style);
  const page = printDocument.createElement('main');
  const heading = printDocument.createElement('h1');
  heading.textContent = title;
  const summary = printDocument.createElement('p');
  summary.textContent = details;
  const printTable = printDocument.importNode(table, true);
  printTable.querySelectorAll('.slot-add').forEach((item) => item.remove());
  printTable.querySelectorAll('button').forEach((event) => {
    const cell = printDocument.createElement('div');
    cell.className = 'timetable-event';
    cell.append(...Array.from(event.childNodes));
    event.replaceWith(cell);
  });
  page.append(heading, summary, printTable);
  printDocument.body.append(page);

  // Reserve a small margin for rounding in the browser's print renderer.
  const availableHeight = (192 * 96) / 25.4;
  const scale = Math.min(1, availableHeight / page.getBoundingClientRect().height);
  page.style.zoom = String(scale);
  page.style.marginInline = 'auto';
  printDocument.body.style.width = '281mm';
  printWindow.addEventListener('afterprint', () => frame.remove(), { once: true });
  try {
    printWindow.focus();
    printWindow.print();
  } catch (error) {
    frame.remove();
    throw error;
  }
}
