// 목록 표를 한눈에 보기 좋게: 긴 글은 두 줄로 줄이고(누르면 펼침), 줄이 많은 표는 쪽으로 나눈다.
// 서버가 이미 쪽을 나눈 표(바로 아래에 nav.pager 가 있는 표)와 입력 칸이 든 표는 건드리지 않는다.
(function () {
  var PAGE = 15, CLIP = 46;

  function tidy(table) {
    var rows = table.tBodies.length ? table.tBodies[0].rows : [];
    for (var r = 0; r < rows.length; r++) {
      var cells = rows[r].cells;
      for (var c = 0; c < cells.length; c++) {
        var td = cells[c];
        if (td.tagName !== 'TD' || td.colSpan > 1) continue;
        var text = (td.textContent || '').trim();
        if (/^\d{4}-\d{2}-\d{2}([ T]\d{2}:\d{2}(:\d{2})?)?$/.test(text) || /^\d{2}-\d{2} \d{2}:\d{2}$/.test(text)) { td.classList.add('nw'); continue; }
        if (text.length <= CLIP || td.querySelector('form,button,input,select,textarea,table,ul,ol,.clip')) continue;
        var box = document.createElement('div');
        box.className = 'clip';
        box.title = text.length > 600 ? text.slice(0, 600) + '…' : text;
        while (td.firstChild) box.appendChild(td.firstChild);
        td.appendChild(box);
      }
    }
  }

  function paginate(wrap, table, key) {
    var body = table.tBodies[0];
    if (!body) return;
    var rows = Array.prototype.filter.call(body.rows, function (tr) { return tr.cells.length && tr.cells[0].colSpan < 2; });
    if (rows.length <= PAGE) return;
    var next = wrap.nextElementSibling;
    if (next && next.classList.contains('pager')) return;                 // 서버가 쪽을 나눈 표
    if (table.querySelector('input:not([type=hidden]),select,textarea') || table.hasAttribute('data-nopage')) return;
    var pages = Math.ceil(rows.length / PAGE), cur = 1;
    try { cur = Math.min(pages, Math.max(1, parseInt(sessionStorage.getItem(key) || '1', 10) || 1)); } catch (e) { cur = 1; }
    var nav = document.createElement('nav');
    nav.className = 'pager';
    nav.setAttribute('aria-label', '쪽 이동');
    wrap.parentNode.insertBefore(nav, wrap.nextSibling);

    function link(label, page, on) {
      var a = document.createElement(on ? 'a' : 'span');
      a.textContent = label;
      if (on) { a.href = '#'; a.addEventListener('click', function (e) { e.preventDefault(); show(page); wrap.scrollIntoView({ block: 'nearest' }); }); }
      return a;
    }
    function show(p) {
      cur = p;
      for (var i = 0; i < rows.length; i++) rows[i].hidden = i < (p - 1) * PAGE || i >= p * PAGE;
      try { sessionStorage.setItem(key, String(p)); } catch (e) { }
      nav.textContent = '';
      var count = document.createElement('span');
      count.className = 'mute';
      count.textContent = '총 ' + rows.length + '건 · ' + ((p - 1) * PAGE + 1) + '–' + Math.min(rows.length, p * PAGE);
      nav.appendChild(count);
      if (p > 1) nav.appendChild(link('이전', p - 1, true));
      var from = Math.max(1, p - 2), to = Math.min(pages, from + 4);
      from = Math.max(1, to - 4);
      for (var n = from; n <= to; n++) {
        var el = link(String(n), n, n !== p);
        if (n === p) { el.className = 'cur'; el.setAttribute('aria-current', 'page'); }
        nav.appendChild(el);
      }
      if (p < pages) nav.appendChild(link('다음', p + 1, true));
    }
    show(cur);
  }

  function init() {
    var loose = document.querySelectorAll('.panel table');             // 패널 안의 작은 표: 글만 다듬는다
    for (var k = 0; k < loose.length; k++) if (!loose[k].classList.contains('cal') && !loose[k].closest('.tw')) tidy(loose[k]);
    var wraps = document.querySelectorAll('.tw');
    for (var i = 0; i < wraps.length; i++) {
      var table = wraps[i].querySelector(':scope > table');
      if (!table || table.classList.contains('cal')) continue;
      tidy(table);
      paginate(wraps[i], table, 'tp:' + location.pathname + location.search + ':' + i);
    }
    document.addEventListener('click', function (e) {
      var box = e.target.closest ? e.target.closest('.clip') : null;
      if (box && !(e.target.closest('a'))) box.classList.toggle('open');
    });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
