/* 지식그래프 그리기(SVG, 외부 라이브러리 없음 — 폐쇄망 용).
   - 법령 포함구조: 법령을 가운데 세로로 쌓고, 근거로 삼는 업종을 좌우에 줄 맞춰 놓은 뒤 곡선으로 잇는다(글자가 겹치지 않는다).
   - 업종 포함(허용) 관계: 힘 기반 배치. 굴려서 확대·축소, 바탕을 끌어 이동, 점을 끌어 옮기기, 올려놓으면 이어진 것만 강조. */
(function () {
  var svg = document.getElementById('gsvg'); if (!svg) return;
  var side = document.getElementById('gside'), NS = 'http://www.w3.org/2000/svg';
  var COLOR = { industry: '#2457d6', class: '#8b5cf6', law: '#0f7a4a' };
  var LAWC = ['#0f7a4a', '#0e7490', '#7c3aed'];   // 법률 · 시행령 · 시행규칙
  fetch(svg.dataset.url, { credentials: 'same-origin' }).then(function (r) { return r.json(); })
    .then(function (g) { if (!g.nodes || !g.nodes.length) return empty(); (g.mode === 'law' ? drawLaw : drawForce)(g); })
    .catch(function () { if (side) side.textContent = '그래프 데이터를 불러오지 못했습니다.'; });

  function el(n, a, text) { var e = document.createElementNS(NS, n); for (var k in a) e.setAttribute(k, a[k]); if (text != null) e.textContent = text; return e; }
  function cut(s, n) { return s.length > n ? s.slice(0, n - 1) + '…' : s; }
  function empty() { svg.style.height = '160px'; svg.appendChild(el('text', { x: '50%', y: 84, 'text-anchor': 'middle', 'class': 'g-empty' }, '표시할 관계가 없습니다.')); }
  function note(msg) {   // 그림 바로 아래(그림이 격자 칸이면 격자 아래)에 한 줄 안내
    var p = document.createElement('p'); p.className = 'hint'; p.textContent = msg;
    var at = svg.parentNode.classList.contains('graph-wrap') ? svg.parentNode : svg;
    at.parentNode.insertBefore(p, at.nextSibling);
  }

  /* ───────── 법령 포함구조 ───────── */
  function drawLaw(g) {
    var laws = g.nodes.filter(function (n) { return n.type === 'law'; }).sort(function (a, b) { return a.level - b.level; });
    var inds = g.nodes.filter(function (n) { return n.type === 'industry'; });
    var byId = {}; g.nodes.forEach(function (n) { byId[n.id] = n; n.links = []; });
    var cited = g.edges.filter(function (e) { return e.type === 'cited' && byId[e.s] && byId[e.t]; });
    cited.forEach(function (e) { byId[e.s].links.push(byId[e.t]); byId[e.t].links.push(byId[e.s]); });
    // 업종은 "가장 위 단계의 근거 법령" 순으로 놓아 선이 덜 엇갈리게 한다.
    inds.forEach(function (n) { n.top = Math.min.apply(null, n.links.map(function (l) { return l.level; }).concat([9])); });
    inds.sort(function (a, b) { return a.top - b.top || a.label.localeCompare(b.label); });
    var left = [], right = [];
    inds.forEach(function (n, i) { (i % 2 ? right : left).push(n); });

    var W = Math.max(svg.clientWidth || 800, 720), ROW = 24, PAD = 34, rows = Math.max(left.length, right.length);
    var H = Math.max(360, rows * ROW + PAD * 2, laws.length * 150);
    svg.style.height = H + 'px'; svg.setAttribute('viewBox', '0 0 ' + W + ' ' + H);
    var BW = Math.min(260, W * 0.3), BH = 58, cx = W / 2, colL = Math.max(170, W * 0.26), colR = W - colL;
    var gEdges = el('g', { 'class': 'g-edges' }), gNodes = el('g', {}); svg.appendChild(gEdges); svg.appendChild(gNodes);

    laws.forEach(function (n, i) { n.x = cx; n.y = H * (i + 1) / (laws.length + 1); n.color = LAWC[Math.min(2, n.level - 1)]; });
    function place(list, x, sideName) { var off = (H - list.length * ROW) / 2 + ROW / 2; list.forEach(function (n, i) { n.x = x; n.y = off + i * ROW; n.side = sideName; }); }
    place(left, colL, 'L'); place(right, colR, 'R');

    // 포함(법 → 시행령 → 시행규칙): 굵은 세로선과 화살표
    var defs = el('defs', {}); var mk = el('marker', { id: 'g-arrow', viewBox: '0 0 10 10', refX: 9, refY: 5, markerWidth: 7, markerHeight: 7, orient: 'auto' });
    mk.appendChild(el('path', { d: 'M0,0 L10,5 L0,10 z', 'class': 'g-arrowhead' })); defs.appendChild(mk); svg.insertBefore(defs, svg.firstChild);
    for (var i = 1; i < laws.length; i++) {
      var a = laws[i - 1], b = laws[i];
      gEdges.appendChild(el('line', { x1: cx, y1: a.y + BH / 2, x2: cx, y2: b.y - BH / 2 - 3, 'class': 'g-contain', 'marker-end': 'url(#g-arrow)' }));
      gEdges.appendChild(el('text', { x: cx + 10, y: (a.y + b.y) / 2 + 4, 'class': 'g-elabel' }, '포함'));
    }
    // 근거(업종 → 법령): 부드러운 곡선. 선 색은 가리키는 법령의 색.
    cited.forEach(function (e) {
      var s = byId[e.s], t = byId[e.t], sx = s.side === 'L' ? s.x + 8 : s.x - 8, tx = s.side === 'L' ? t.x - BW / 2 : t.x + BW / 2, mx = (sx + tx) / 2;
      e.path = el('path', { d: 'M' + sx + ',' + s.y + ' C' + mx + ',' + s.y + ' ' + mx + ',' + t.y + ' ' + tx + ',' + t.y, 'class': 'g-cite', stroke: t.color });
      gEdges.appendChild(e.path);
    });

    laws.forEach(function (n) {
      var gr = el('g', { 'class': 'g-law', tabindex: 0 });
      gr.appendChild(el('rect', { x: n.x - BW / 2, y: n.y - BH / 2, width: BW, height: BH, rx: 12, fill: n.color }));
      gr.appendChild(el('text', { x: n.x, y: n.y - 5, 'text-anchor': 'middle', 'class': 'g-lawname' }, cut(n.label, Math.floor(BW / 13))));
      gr.appendChild(el('text', { x: n.x, y: n.y + 15, 'text-anchor': 'middle', 'class': 'g-lawsub' },
        ['법률', '시행령', '시행규칙'][Math.min(2, n.level - 1)] + ' · ' + (n.unknown ? '근거 업종 없음' : '근거 업종 ' + n.count + '개')));
      gr.appendChild(el('title', {}, n.label));
      gNodes.appendChild(gr); n.g = gr; hover(gr, n);
    });
    inds.forEach(function (n) {
      var gr = el('g', { 'class': 'g-ind', tabindex: 0 }), L = n.side === 'L';
      gr.appendChild(el('circle', { cx: n.x, cy: n.y, r: 5, fill: COLOR.industry }));
      var code = n.label.slice(0, 4), name = n.label.slice(5), room = Math.max(8, Math.floor((colL - 60) / 12.5));
      var t = el('text', { x: L ? n.x - 12 : n.x + 12, y: n.y + 4, 'text-anchor': L ? 'end' : 'start' });
      t.appendChild(el('tspan', { 'class': 'g-code' }, code + ' ')); t.appendChild(el('tspan', {}, cut(name, room)));
      gr.appendChild(t); gr.appendChild(el('title', {}, n.label + ' — 누르면 업종 상세를 엽니다'));
      gr.addEventListener('click', function () { location.href = svg.dataset.detail + n.id.slice(1); });
      gr.addEventListener('keydown', function (ev) { if (ev.key === 'Enter') location.href = svg.dataset.detail + n.id.slice(1); });
      gNodes.appendChild(gr); n.g = gr; hover(gr, n);
    });
    function hover(gr, n) {
      function on() {
        svg.classList.add('g-focus'); n.g.classList.add('on'); n.links.forEach(function (o) { o.g.classList.add('on'); });
        cited.forEach(function (e) { if (e.s === n.id || e.t === n.id) e.path.classList.add('on'); });
      }
      function off() {
        svg.classList.remove('g-focus'); g.nodes.forEach(function (o) { if (o.g) o.g.classList.remove('on'); });
        cited.forEach(function (e) { e.path.classList.remove('on'); });
      }
      gr.addEventListener('mouseenter', on); gr.addEventListener('mouseleave', off); gr.addEventListener('focus', on); gr.addEventListener('blur', off);
    }
    if (g.truncated) note('근거 업종이 많아 60개까지만 그렸습니다. 전체는 업종 목록에서 근거법령으로 찾을 수 있습니다.');
    else note('업종이나 법령에 마우스를 올리면 이어진 것만 진하게 보입니다. 업종을 누르면 상세 화면이 열립니다.');
  }

  /* ───────── 업종 포함(허용) 관계: 힘 기반 배치 ───────── */
  function drawForce(g) {
    var W = svg.clientWidth || 800, H = svg.clientHeight || 620, N = g.nodes, idx = {};
    var view = el('g', {}); svg.appendChild(view);
    var defs = el('defs', {}); var mk = el('marker', { id: 'g-arrow', viewBox: '0 0 10 10', refX: 10, refY: 5, markerWidth: 6, markerHeight: 6, orient: 'auto' });
    mk.appendChild(el('path', { d: 'M0,0 L10,5 L0,10 z', 'class': 'g-arrowhead ok' })); defs.appendChild(mk); svg.insertBefore(defs, svg.firstChild);
    N.forEach(function (n, i) {
      idx[n.id] = n; n.links = []; n.vx = 0; n.vy = 0;
      var ang = i * 2.399963, rad = 30 + 16 * Math.sqrt(i);          // 해바라기 꼴로 고르게 펼쳐 시작한다
      n.x = W / 2 + Math.cos(ang) * rad; n.y = H / 2 + Math.sin(ang) * rad;
      n.r = n.type === 'industry' ? (n.center ? 13 : 7) : (n.type === 'class' ? 8 + Math.min(14, Math.sqrt(n.size || 1)) : 9);
    });
    var E = g.edges.filter(function (e) { return idx[e.s] && idx[e.t]; });
    E.forEach(function (e) { idx[e.s].links.push(idx[e.t]); idx[e.t].links.push(idx[e.s]); });
    var gE = el('g', {}), gN = el('g', {}); view.appendChild(gE); view.appendChild(gN);
    E.forEach(function (e) {
      e.line = el('line', { 'class': 'rel-' + (e.type === 'allows' ? 'allow' : e.type), 'stroke-width': e.type === 'allows' ? 1.8 : 1 });
      if (e.type === 'allows') e.line.setAttribute('marker-end', 'url(#g-arrow)');
      gE.appendChild(e.line);
    });
    var k = 1, tx = 0, ty = 0;                                        // 확대 배율과 이동
    function apply() { view.setAttribute('transform', 'translate(' + tx + ',' + ty + ') scale(' + k + ')'); }
    function pt(ev) { var b = svg.getBoundingClientRect(); return { x: (ev.clientX - b.left - tx) / k, y: (ev.clientY - b.top - ty) / k }; }
    N.forEach(function (n) {
      var gr = el('g', { 'class': 'g-node' + (n.center ? ' center' : '') });
      var c = el('circle', { r: n.r, fill: n.deleted ? '#98a2b3' : COLOR[n.type], tabindex: 0 });
      var many = N.length > 45 && n.type === 'industry' && !n.center;   // 점이 많으면 이름은 올려놓았을 때만
      var t = el('text', { 'text-anchor': 'middle', 'class': many ? 'g-lazy' : '' }, cut(n.label, n.center ? 24 : 15));
      gr.appendChild(c); gr.appendChild(t); gr.appendChild(el('title', {}, n.label)); gN.appendChild(gr); n.g = gr; n.c = c; n.t = t;
      function pick() { show(n, E, idx); }
      c.addEventListener('click', pick); c.addEventListener('keydown', function (ev) { if (ev.key === 'Enter') pick(); });
      c.addEventListener('pointerdown', function (ev) { n.drag = true; c.setPointerCapture(ev.pointerId); ev.stopPropagation(); });
      c.addEventListener('pointermove', function (ev) { if (n.drag) { var p = pt(ev); n.x = p.x; n.y = p.y; n.vx = n.vy = 0; n.pinned = true; tick(0.3); } });
      c.addEventListener('pointerup', function () { n.drag = false; });
      function on() { svg.classList.add('g-focus'); gr.classList.add('on'); n.links.forEach(function (o) { o.g.classList.add('on'); }); E.forEach(function (e) { if (e.s === n.id || e.t === n.id) e.line.classList.add('on'); }); }
      function off() { svg.classList.remove('g-focus'); N.forEach(function (o) { o.g.classList.remove('on'); }); E.forEach(function (e) { e.line.classList.remove('on'); }); }
      gr.addEventListener('mouseenter', on); gr.addEventListener('mouseleave', off); c.addEventListener('focus', on); c.addEventListener('blur', off);
    });
    var REP = N.length > 60 ? 5200 : 3800, LEN = N.length > 60 ? 120 : 105;
    function tick(alpha, quiet) {
      for (var i = 0; i < N.length; i++) for (var j = i + 1; j < N.length; j++) {
        var a = N[i], b = N[j], dx = a.x - b.x, dy = a.y - b.y, d2 = dx * dx + dy * dy + 0.01, d = Math.sqrt(d2), f = REP / d2, min = a.r + b.r + 26;
        if (d < min) f += (min - d) * 0.6;                           // 겹치지 않게 밀어낸다
        a.vx += dx / d * f; a.vy += dy / d * f; b.vx -= dx / d * f; b.vy -= dy / d * f;
      }
      E.forEach(function (e) { var a = idx[e.s], b = idx[e.t], dx = b.x - a.x, dy = b.y - a.y, d = Math.sqrt(dx * dx + dy * dy) + 0.01, f = (d - LEN) * 0.025; a.vx += dx / d * f; a.vy += dy / d * f; b.vx -= dx / d * f; b.vy -= dy / d * f; });
      N.forEach(function (n) {
        n.vx += (W / 2 - n.x) * 0.006; n.vy += (H / 2 - n.y) * 0.006;
        if (!n.drag && !n.pinned) { n.x += Math.max(-30, Math.min(30, n.vx * alpha)); n.y += Math.max(-30, Math.min(30, n.vy * alpha)); }
        n.vx *= 0.8; n.vy *= 0.8;
      });
      if (!quiet) paint();
    }
    function paint() {
      E.forEach(function (e) {
        var a = idx[e.s], b = idx[e.t], dx = b.x - a.x, dy = b.y - a.y, d = Math.sqrt(dx * dx + dy * dy) + 0.01;
        e.line.setAttribute('x1', a.x + dx / d * a.r); e.line.setAttribute('y1', a.y + dy / d * a.r);
        e.line.setAttribute('x2', b.x - dx / d * (b.r + 2)); e.line.setAttribute('y2', b.y - dy / d * (b.r + 2));
      });
      N.forEach(function (n) { n.c.setAttribute('cx', n.x); n.c.setAttribute('cy', n.y); n.t.setAttribute('x', n.x); n.t.setAttribute('y', n.y + n.r + 13); });
    }
    function fit() {                                                  // 전체가 보이도록 맞춘다
      var x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9;
      N.forEach(function (n) { x0 = Math.min(x0, n.x - 60); y0 = Math.min(y0, n.y - 20); x1 = Math.max(x1, n.x + 60); y1 = Math.max(y1, n.y + 30); });
      k = Math.max(0.3, Math.min(1.4, Math.min(W / (x1 - x0), H / (y1 - y0))));
      tx = (W - (x0 + x1) * k) / 2; ty = (H - (y0 + y1) * k) / 2; apply();
    }
    // 자리를 먼저 다 잡은 뒤 한 번에 그린다(움직이는 동안 읽기 어렵고, 화면 맞춤이 어긋나지 않게).
    for (var s = 0; s < (N.length > 150 ? 220 : 320); s++) tick(1, true);
    paint(); fit();
    svg.addEventListener('wheel', function (ev) {
      ev.preventDefault(); var b = svg.getBoundingClientRect(), mx = ev.clientX - b.left, my = ev.clientY - b.top, nk = Math.max(0.3, Math.min(3, k * (ev.deltaY < 0 ? 1.15 : 1 / 1.15)));
      tx = mx - (mx - tx) * nk / k; ty = my - (my - ty) * nk / k; k = nk; apply();
    }, { passive: false });
    var pan = null;
    svg.addEventListener('pointerdown', function (ev) { pan = { x: ev.clientX - tx, y: ev.clientY - ty }; svg.classList.add('g-pan'); });
    svg.addEventListener('pointermove', function (ev) { if (pan) { tx = ev.clientX - pan.x; ty = ev.clientY - pan.y; apply(); } });
    window.addEventListener('pointerup', function () { pan = null; svg.classList.remove('g-pan'); });
    note('굴려서 확대·축소, 바탕을 끌어 이동, 점을 끌어 옮길 수 있습니다. 점에 올려놓으면 이어진 것만 진하게 보입니다.');
    if (g.truncated && side) side.insertAdjacentHTML('beforeend', '<p class="hint">연결이 많아 일부만 표시했습니다. 단계를 줄여 보세요.</p>');
  }

  function show(n, E, idx) {
    if (!side) return;
    var d = document.createElement('div'), h = document.createElement('h2'); h.textContent = n.label; d.appendChild(h);
    var kind = { industry: '업종', class: '분류', law: '법령' }[n.type]; var p = document.createElement('p'); p.textContent = kind + (n.deleted ? ' (삭제된 업종)' : ''); d.appendChild(p);
    var ul = document.createElement('ul');
    E.forEach(function (e) { var o = e.s === n.id ? e.t : (e.t === n.id ? e.s : null); if (!o) return; var li = document.createElement('li');
      li.textContent = (e.type === 'allows' ? (e.s === n.id ? '허용 → ' : '← 제한 ') : (e.type === 'contains' ? (e.s === n.id ? '하위 법령 ' : '상위 법령 ') : (e.type === 'belongs' ? '분류 ' : '근거 '))) + idx[o].label; ul.appendChild(li); });
    d.appendChild(ul);
    if (n.type === 'industry') { var a = document.createElement('a'); a.className = 'btn sec sm'; a.href = svg.dataset.detail + n.id.slice(1); a.textContent = '업종 상세'; d.appendChild(a);
      var b = document.createElement('a'); b.className = 'btn sm'; b.href = location.pathname + '?view=industry&q=' + n.id.slice(1); b.textContent = '이 업종 중심으로'; d.appendChild(b); }
    side.replaceChildren(d);
  }
})();
