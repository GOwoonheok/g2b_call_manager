/* 업종 지식그래프: 의존성 없는 간단한 힘 기반 배치(SVG). 폐쇄망 용. */
(function () {
  var svg = document.getElementById('gsvg'); if (!svg) return;
  var side = document.getElementById('gside'), NS = 'http://www.w3.org/2000/svg';
  var COLOR = { industry: '#2457d6', class: '#8b5cf6', law: '#0f7a4a' };
  fetch(svg.dataset.url, { credentials: 'same-origin' }).then(function (r) { return r.json(); }).then(draw)
    .catch(function () { side.textContent = '그래프 데이터를 불러오지 못했습니다.'; });
  function el(n, a) { var e = document.createElementNS(NS, n); for (var k in a) e.setAttribute(k, a[k]); return e; }
  function draw(g) {
    var W = svg.clientWidth || 800, H = svg.clientHeight || 620, N = g.nodes, idx = {};
    var lv = {}; N.forEach(function (n) { if (n.type === 'law' && n.level) { lv[n.level] = (lv[n.level] || 0) + 1; } });
    var seen = {};
    N.forEach(function (n) { if (n.type === 'law' && n.level) { seen[n.level] = (seen[n.level] || 0) + 1; n.fixed = true; n.fx = W / 2 + (seen[n.level] - (lv[n.level] + 1) / 2) * 220; n.fy = 70 + (n.level - 1) * 130; } });
    N.forEach(function (n, i) { idx[n.id] = n; n.x = W / 2 + Math.cos(i) * (80 + (i % 7) * 30); n.y = H / 2 + Math.sin(i) * (80 + (i % 5) * 30); n.vx = 0; n.vy = 0; n.r = n.type === 'industry' ? (n.center ? 12 : 7) : (n.type === 'class' ? 7 + Math.min(14, Math.sqrt(n.size || 1)) : 8); });
    var E = g.edges.filter(function (e) { return idx[e.s] && idx[e.t]; });
    var lines = E.map(function (e) { var l = el('line', { 'class': 'rel-' + (e.type === 'allows' ? 'allow' : e.type), 'stroke-width': e.type === 'allows' ? 1.6 : 1 }); svg.appendChild(l); return l; });
    var nodes = N.map(function (n) {
      var c = el('circle', { r: n.r, fill: n.deleted ? '#98a2b3' : COLOR[n.type], tabindex: 0 }), t = el('text', { 'text-anchor': 'middle' });
      t.textContent = n.label.length > 14 ? n.label.slice(0, 13) + '…' : n.label;
      svg.appendChild(c); svg.appendChild(t); n.c = c; n.t = t;
      function pick() { show(n, E, idx); }
      c.addEventListener('click', pick); c.addEventListener('keydown', function (ev) { if (ev.key === 'Enter') pick(); });
      c.addEventListener('pointerdown', function (ev) { n.drag = true; c.setPointerCapture(ev.pointerId); });
      c.addEventListener('pointermove', function (ev) { if (n.drag) { var b = svg.getBoundingClientRect(); n.x = ev.clientX - b.left; n.y = ev.clientY - b.top; n.vx = n.vy = 0; tick(0.3); } });
      c.addEventListener('pointerup', function () { n.drag = false; });
      return n;
    });
    var it = 0;
    function tick(alpha) {
      for (var i = 0; i < N.length; i++) for (var j = i + 1; j < N.length; j++) {
        var a = N[i], b = N[j], dx = a.x - b.x, dy = a.y - b.y, d2 = dx * dx + dy * dy + 0.01, f = 2600 / d2, d = Math.sqrt(d2);
        a.vx += dx / d * f; a.vy += dy / d * f; b.vx -= dx / d * f; b.vy -= dy / d * f;
      }
      E.forEach(function (e) { var a = idx[e.s], b = idx[e.t], dx = b.x - a.x, dy = b.y - a.y, d = Math.sqrt(dx * dx + dy * dy) + 0.01, f = (d - 90) * 0.02; a.vx += dx / d * f; a.vy += dy / d * f; b.vx -= dx / d * f; b.vy -= dy / d * f; });
      N.forEach(function (n) { n.vx += (W / 2 - n.x) * 0.004; n.vy += (H / 2 - n.y) * 0.004; if (n.fixed) { n.x = n.fx; n.y = n.fy; } else if (!n.drag) { n.x += n.vx * alpha; n.y += n.vy * alpha; } n.vx *= 0.82; n.vy *= 0.82;
        n.x = Math.max(20, Math.min(W - 20, n.x)); n.y = Math.max(20, Math.min(H - 20, n.y)); });
      E.forEach(function (e, k) { var a = idx[e.s], b = idx[e.t]; lines[k].setAttribute('x1', a.x); lines[k].setAttribute('y1', a.y); lines[k].setAttribute('x2', b.x); lines[k].setAttribute('y2', b.y); });
      N.forEach(function (n) { n.c.setAttribute('cx', n.x); n.c.setAttribute('cy', n.y); n.t.setAttribute('x', n.x); n.t.setAttribute('y', n.y + n.r + 11); });
    }
    (function loop() { tick(1); if (++it < 260) requestAnimationFrame(loop); })();
    if (g.truncated) side.insertAdjacentHTML('beforeend', '<p class="hint">연결이 많아 일부만 표시했습니다. 단계를 줄여 보세요.</p>');
  }
  function show(n, E, idx) {
    var d = document.createElement('div'), h = document.createElement('h2'); h.textContent = n.label; d.appendChild(h);
    var kind = { industry: '업종', class: '분류', law: '법령' }[n.type]; var p = document.createElement('p'); p.textContent = kind + (n.deleted ? ' (삭제된 업종)' : ''); d.appendChild(p);
    var ul = document.createElement('ul');
    E.forEach(function (e) { var o = e.s === n.id ? e.t : (e.t === n.id ? e.s : null); if (!o) return; var li = document.createElement('li');
      li.textContent = (e.type === 'allows' ? (e.s === n.id ? '허용 → ' : '← 제한 ') : (e.type === 'contains' ? (e.s === n.id ? '하위 법령 ' : '상위 법령 ') : (e.type === 'belongs' ? '분류 ' : '근거 '))) + idx[o].label; ul.appendChild(li); });
    d.appendChild(ul);
    if (n.type === 'industry') { var a = document.createElement('a'); a.className = 'btn sec sm'; a.href = svg.dataset.detail + n.id.slice(1); a.textContent = '업종 상세'; d.appendChild(a);
      var b = document.createElement('a'); b.className = 'btn sm'; b.href = location.pathname + '?q=' + n.id.slice(1); b.textContent = '이 업종 중심으로'; d.appendChild(b); }
    side.replaceChildren(d);
  }
})();
