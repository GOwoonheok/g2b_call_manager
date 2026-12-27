// 기관 상담 질문(챗봇 형태). 1) 근거 찾기(/consult/ask) → 오른쪽에 근거 2) 그 근거로 핵심 답변(/consult/answer) → 왼쪽 말풍선.
// 화면에 넣는 글은 모두 textContent 로 넣는다(HTML 로 해석하지 않음). 대화 내용은 이 화면에만 있고 서버에 저장하지 않는다.
(function () {
  var root = document.getElementById('chat');
  if (!root) return;
  var base = root.getAttribute('data-base').replace(/\/$/, '');
  var log = document.getElementById('chat-log'), form = document.getElementById('chat-form'), box = document.getElementById('chat-q');
  var evList = document.getElementById('ev-list'), evMeta = document.getElementById('ev-meta'), sendBtn = document.getElementById('chat-send');
  var busy = false, turns = [], active = null;
  var pipe = document.getElementById('ev-pipe'), filterBar = document.getElementById('ev-filter');
  filterBar.addEventListener('click', function (e) {
    if (e.target.tagName !== 'BUTTON' || !active) return;
    active.filter = e.target.getAttribute('data-f') || ''; showEvidence(active);
  });

  function el(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
  function scrollEnd() { log.scrollTop = log.scrollHeight; }
  function grow() { box.style.height = 'auto'; box.style.height = Math.min(box.scrollHeight, 160) + 'px'; }

  function post(path, data) {
    var body = new URLSearchParams();
    var csrf = document.getElementById('chat-csrf');
    body.append(csrf.name, csrf.value);
    Object.keys(data).forEach(function (k) { body.append(k, data[k]); });
    return fetch(base + path, { method: 'POST', body: body, credentials: 'same-origin', headers: { 'Accept': 'application/json' }, redirect: 'manual' })
      .then(function (r) {
        if (r.status === 429) throw new Error('요청이 많습니다. 잠시 뒤에 다시 보내 주세요.');
        var ct = r.headers.get('content-type') || '';
        if (!r.ok || ct.indexOf('json') < 0) throw new Error('연결이 끊겼거나 화면이 오래됐습니다. 새로 고침한 뒤 다시 보내 주세요.');
        return r.json();
      });
  }

  // ---- 마크다운(굵게 · 목록 · 제목 · 근거 번호)만 안전하게 그린다 ----
  function inline(parent, text, turn) {
    text.split(/(\*\*[^*]+\*\*|\[\d{1,2}\])/).forEach(function (part) {
      if (!part) return;
      var m;
      if ((m = /^\*\*([^*]+)\*\*$/.exec(part))) parent.appendChild(el('strong', null, m[1]));
      else if ((m = /^\[(\d{1,2})\]$/.exec(part)) && turn && turn.cards[+m[1] - 1]) {
        var b = el('button', 'cite', m[1]); b.type = 'button'; b.title = '근거 ' + m[1] + ' 보기';
        b.addEventListener('click', function () { showEvidence(turn, +m[1]); });
        parent.appendChild(b);
      } else parent.appendChild(document.createTextNode(part));
    });
  }
  function markdown(target, src, turn, issues) {
    var list = null, kind = null, idx = -1;
    function flag(node) {                      // 근거 대조를 통과하지 못한 줄에 표시
      var why = issues && issues[idx];
      if (why) { node.classList.add('unverified'); node.title = why; node.appendChild(el('span', 'unv-note', ' ⚠ ' + why)); }
    }
    var lines = src.replace(/\r/g, '').split('\n'), tbody = null;
    var SEP = /^\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?$/;
    function cells(t) { return t.replace(/^\|/, '').replace(/\|$/, '').split('|').map(function (c) { return c.trim(); }); }
    function nextLine(i) { for (var k = i + 1; k < lines.length; k++) if (lines[k].trim()) return lines[k].trim(); return ''; }
    lines.forEach(function (line, li) {
      var t = line.trim(), m;
      if (!t) { list = null; tbody = null; return; }
      idx++;
      // 표(| 칸 | 칸 |): 머리 행 · 구분선 · 자료 행. 줄 번호(idx)는 서버의 대조와 같게 빈 줄만 빼고 센다.
      if (t.charAt(0) === '|') {
        list = null;
        if (SEP.test(t)) return;
        var head = SEP.test(nextLine(li));
        if (!tbody || head) {
          var wrap = el('div', 'chat-tw'), table = el('table', 'chat-table');
          if (head) {
            var hr = el('tr'); cells(t).forEach(function (c) { var th = el('th'); th.scope = 'col'; inline(th, c, turn); hr.appendChild(th); });
            var thead = el('thead'); thead.appendChild(hr); table.appendChild(thead);
          }
          tbody = el('tbody'); table.appendChild(tbody); wrap.appendChild(table); target.appendChild(wrap);
          if (head) return;
        }
        var tr = el('tr'), last = null;
        cells(t).forEach(function (c) { last = el('td'); inline(last, c, turn); tr.appendChild(last); });
        var why = issues && issues[idx];
        if (why && last) { tr.classList.add('unverified'); tr.title = why; last.appendChild(el('span', 'unv-note', ' ⚠ ' + why)); }
        tbody.appendChild(tr); return;
      }
      tbody = null;
      if ((m = /^#{1,4}\s+(.*)$/.exec(t))) { list = null; var h = el('h3'); inline(h, m[1], turn); flag(h); target.appendChild(h); return; }
      if ((m = /^[-*•]\s+(.*)$/.exec(t)) || (m = /^\d+[.)]\s+(.*)$/.exec(t))) {
        var k = /^\d/.test(t) ? 'ol' : 'ul';
        if (!list || kind !== k) { list = el(k); kind = k; target.appendChild(list); }
        var li = el('li'); inline(li, m[1], turn); flag(li); list.appendChild(li); return;
      }
      list = null; var p = el('p'); inline(p, t, turn); flag(p); target.appendChild(p);
    });
  }

  // ---- 오른쪽 근거 ----
  function showEvidence(turn, focusNo) {
    active = turn;
    Array.prototype.forEach.call(log.querySelectorAll('.bubble.ai'), function (b) { b.classList.toggle('on', b === turn.bubble); });
    evList.textContent = '';
    var lv = turn.level === 'strict' ? '70% 이상' : (turn.level === 'normal' ? '50% 이상' : '기준 없음');
    var cnt = { DOC: 0, IND: 0, LAW: 0, KG: 0 };
    turn.cards.forEach(function (c) { cnt[c.type] = (cnt[c.type] || 0) + 1; });
    evMeta.textContent = '근거 ' + turn.cards.length + '건';
    pipe.textContent = '기관 자료: 후보 50건(뜻+낱말) → 리랭킹 → 관련도 ' + lv + ' → 상위 ' + (turn.topK || 8) + '건 중 ' + cnt.DOC + '건'
      + (cnt.KG ? ' · 지식그래프 ' + cnt.KG + '건' : '') + (turn.law ? ' · 업종 DB ' + cnt.IND + '건 · 법령 ' + cnt.LAW + '건' : ' · 법령 연계 끔');
    filterBar.hidden = !turn.cards.length;
    Array.prototype.forEach.call(filterBar.querySelectorAll('button'), function (b) { b.classList.toggle('on', (b.getAttribute('data-f') || '') === (turn.filter || '')); });
    if (!turn.cards.length) { evList.appendChild(el('p', 'mute', '기준을 넘는 근거가 없습니다. 근거 기준을 넓히거나 다른 표현으로 물어 보세요.')); return; }
    var order = turn.cards.slice().sort(function (a, b) { return (turn.used.indexOf(b.no) >= 0) - (turn.used.indexOf(a.no) >= 0) || a.no - b.no; });
    order.forEach(function (c) {
      if (turn.filter && c.type !== turn.filter) return;
      var used = turn.used.indexOf(c.no) >= 0;
      var card = el('article', 'ev' + (used ? ' used' : '')); card.id = 'ev-' + c.no;
      var head = el('div', 'ev-h');
      head.appendChild(el('span', 'cite', String(c.no)));
      head.appendChild(el('strong', null, c.title || c.file || '근거'));
      card.appendChild(head);
      var tags = el('div', 'ev-tags');
      if (used) tags.appendChild(el('span', 'badge st-APPLIED', '답변에 쓴 근거'));
      tags.appendChild(el('span', 'badge st-INFO', c.type === 'IND' ? '업종 DB' : (c.type === 'LAW' ? '법령' : (c.type === 'KG' ? '지식그래프' : '기관 자료'))));
      var g = c.grade === 'high' ? 'st-APPLIED' : (c.grade === 'mid' ? 'st-SUBMITTED' : 'st-REJECTED');
      if (c.type === 'DOC') {
        tags.appendChild(el('span', 'badge ' + g, '리랭크 관련도 ' + c.pct + '%'));
        if (c.vpct != null) tags.appendChild(el('span', 'hint', '뜻 유사도 ' + c.vpct + '%'));
        if (c.kg) tags.appendChild(el('span', 'badge st-INFO', '지식그래프에도 있음'));
      } else if (c.type === 'KG') tags.appendChild(el('span', 'badge st-APPLIED', '관계 ' + (c.facts || 1) + '건 · 원문 확인됨'));
      else if (c.type === 'IND') tags.appendChild(el('span', 'badge ' + g, '뜻 유사도 ' + c.pct + '%'));
      else if (c.noText) tags.appendChild(el('span', 'badge st-REJECTED', '본문 미보관 · AI 미사용'));
      else tags.appendChild(el('span', 'badge st-APPLIED', '조문 일치'));
      if (c.garbled >= 30) tags.appendChild(el('span', 'badge st-REJECTED', '글자 깨짐 ' + c.garbled + '% · AI 미사용'));
      else if (c.garbled) tags.appendChild(el('span', 'badge st-SUBMITTED', '일부 글자 깨짐 ' + c.garbled + '% (□ 표시)'));
      if ((c.type !== 'LAW' || !c.noText) && !(c.garbled >= 30)) { if (!c.llm) tags.appendChild(el('span', 'hint', 'AI에 주지 않음(관련도 50% 미만 또는 순위 밖)')); }
      if (c.internal) tags.appendChild(el('span', 'badge st-REJECTED', '내부 전용'));
      card.appendChild(tags);
      var meta = [c.file, c.section, c.page != null ? c.page + '쪽' : null].filter(Boolean).join(' · ');
      if (meta) card.appendChild(el('p', 'hint', meta));
      var txt = el('div', 'ev-text', c.text); card.appendChild(txt);
      if ((c.text || '').length > 220) {
        var more = el('button', 'linklike', '더 보기'); more.type = 'button';
        more.addEventListener('click', function () { var open = txt.classList.toggle('open'); more.textContent = open ? '접기' : '더 보기'; });
        card.appendChild(more);
      }
      if (c.type === 'IND' || c.type === 'LAW') {
        var la = el('div', 'ev-act');
        if (c.code4) { var a1 = el('a', 'btn sm', '업종 상세 열기'); a1.href = base + '/industries/' + c.code4; a1.target = '_blank'; a1.rel = 'noopener'; la.appendChild(a1); }
        if (c.mst) { var a2 = el('a', 'btn sm', '법령 화면 열기'); a2.href = base + '/laws/' + encodeURIComponent(c.mst); a2.target = '_blank'; a2.rel = 'noopener'; la.appendChild(a2); }
        if (c.lawUrl) { var a3 = el('a', 'btn sec sm', '국가법령정보센터'); a3.href = c.lawUrl; a3.target = '_blank'; a3.rel = 'noopener noreferrer'; la.appendChild(a3); }
        card.appendChild(la);
      }
      if (c.docId != null) {
        var act = el('div', 'ev-act');
        var view = base + '/consult/view/' + c.docId + '?version=' + encodeURIComponent(c.version == null ? '' : c.version)
          + (c.chunkNo != null ? '&chunk=' + c.chunkNo : '') + (c.page != null ? '&dp=' + c.page : '') + (c.chunkNo != null ? '#hit' : '');
        var open = el('button', 'btn sm', '해당 쪽 열기'); open.type = 'button';
        var holder = el('div', 'ev-page');
        open.addEventListener('click', function () {
          if (!c.pdf) { popup(view); return; }
          if (holder.firstChild) { holder.textContent = ''; open.textContent = '해당 쪽 열기'; return; }
          var img = el('img'); img.alt = (c.file || '원본') + ' ' + c.page + '쪽';
          img.src = base + '/consult/page/' + c.docId + '?version=' + encodeURIComponent(c.version) + '&n=' + c.page;
          img.addEventListener('error', function () { holder.textContent = ''; holder.appendChild(el('p', 'hint', '쪽 그림을 불러오지 못했습니다. "크게 보기"로 열어 보세요.')); });
          var big = el('button', 'linklike', '크게 보기(앞뒤 쪽 넘기기)'); big.type = 'button'; big.addEventListener('click', function () { popup(view); });
          holder.appendChild(img); holder.appendChild(big); open.textContent = '쪽 닫기';
        });
        var dl = el('a', 'btn sec sm', '원본 받기'); dl.href = base + '/consult/open/' + c.docId + '?version=' + encodeURIComponent(c.version == null ? '' : c.version) + '&dl=true';
        act.appendChild(open); act.appendChild(dl); card.appendChild(act); card.appendChild(holder);
      }
      evList.appendChild(card);
    });
    if (focusNo) {
      var t = document.getElementById('ev-' + focusNo);
      if (t) { t.scrollIntoView({ block: 'nearest', behavior: 'smooth' }); t.classList.add('flash'); setTimeout(function () { t.classList.remove('flash'); }, 1600); }
    }
  }
  function popup(url) {
    var w = Math.min(1100, screen.availWidth - 40), h = Math.min(1000, screen.availHeight - 60);
    var win = window.open(url, 'ppsViewer', 'popup=yes,width=' + w + ',height=' + h + ',left=' + Math.max(0, (screen.availWidth - w) / 2) + ',top=20,resizable=yes,scrollbars=yes');
    if (win) win.focus(); else location.href = url;
  }

  // ---- 대화 ----
  function saveToQna(turn) {
    var f = el('form'); f.method = 'post'; f.action = base + '/qna/prefill';
    var csrf = document.getElementById('chat-csrf');
    [[csrf.name, csrf.value], ['question', turn.q], ['answer', turn.answer.replace(/\*\*/g, '')], ['lawRefs', turn.refs || '']].forEach(function (p) {
      var i = el('input'); i.type = 'hidden'; i.name = p[0]; i.value = p[1]; f.appendChild(i);
    });
    document.body.appendChild(f); f.submit();
  }

  function ask(q) {
    if (busy) return;
    q = q.trim();
    if (q.length < 2) return;
    busy = true; sendBtn.disabled = true;
    var empty = document.getElementById('chat-empty'); if (empty) empty.remove();
    var me = el('div', 'bubble me'); me.appendChild(el('p', null, q)); log.appendChild(me);
    var ai = el('div', 'bubble ai'); var body = el('div', 'bubble-body');
    var wait = el('p', 'typing', '근거를 찾는 중…'); body.appendChild(wait); ai.appendChild(body); log.appendChild(ai);
    box.value = ''; grow(); scrollEnd();
    var turn = { q: q, cards: [], used: [], bubble: ai, level: document.getElementById('chat-level').value,
      topK: +document.getElementById('chat-topk').value, law: document.getElementById('chat-law').checked };
    turns.push(turn);
    ai.addEventListener('click', function (e) { if (e.target.tagName !== 'BUTTON' && turn.cards) showEvidence(turn); });

    function fail(msg) { body.textContent = ''; body.appendChild(el('p', 'chat-err', msg)); done(); }
    function done() { busy = false; sendBtn.disabled = false; scrollEnd(); box.focus(); }

    post('/consult/ask', { query: q, kind: document.getElementById('chat-kind').value, scope: document.getElementById('chat-scope').value, level: turn.level, topk: turn.topK, law: turn.law })
      .then(function (r) {
        if (r.error) { fail(r.error); return null; }
        turn.cards = r.cards || []; turn.level = r.level || turn.level; turn.topK = r.topK || turn.topK;
        showEvidence(turn);
        if (!turn.cards.some(function (c) { return c.llm; })) { fail(turn.cards.some(function (c) { return c.garbled >= 30; }) ? '찾은 근거의 글자가 깨져 있어 답변을 만들지 않았습니다. 원본 PDF 의 글꼴에 문자 정보가 없어 글이 코드로 저장된 자료입니다. 지식관리에서 그 자료를 원본 파일(hwp·docx)이나 글자 인식(OCR)한 PDF 로 교체해야 합니다.' : turn.cards.length ? '찾은 근거의 관련도가 낮아(50% 미만) 답변을 만들지 않았습니다. 근거 없이 답을 지어내지 않습니다. 오른쪽 근거를 직접 살펴보거나 다른 표현으로 물어 보세요.'
          : '근거를 찾지 못해 답변을 만들지 않았습니다. 근거 없이 답을 지어내지 않습니다. 다른 표현으로 묻거나 자료 종류·범위를 바꿔 보세요.'); return null; }
        if (!r.aiOn) { fail('AI 엔진이 꺼져 있어 근거만 찾았습니다. 오른쪽 근거 ' + turn.cards.length + '건을 확인하세요.'); return null; }
        wait.textContent = '근거 ' + turn.cards.length + '건을 찾았습니다. 근거만으로 답변을 정리하고 대조하는 중…';
        return post('/consult/answer', { sid: r.sid, query: q });
      })
      .then(function (a) {
        if (!a) return;
        if (a.error) { fail(a.error); return; }
        turn.answer = a.answer; turn.used = a.used || []; turn.refs = a.refs || '';
        body.textContent = '';
        var issues = {}, v = a.verify || { checked: 0, issues: [] };
        (v.issues || []).forEach(function (x) { issues[x.line] = x.why; });
        markdown(body, a.answer, turn, issues);
        if (a.needsCheck) { var nc = el('p', 'chat-check'); nc.appendChild(el('strong', null, '확인 필요 ')); nc.appendChild(document.createTextNode(a.needsCheck)); body.appendChild(nc); }
        var foot = el('div', 'bubble-foot');
        var conf = a.confidence === 'high' ? ['st-APPLIED', '확신 높음'] : (a.confidence === 'low' ? ['st-REJECTED', '확신 낮음'] : ['st-SUBMITTED', '확신 보통']);
        var nIssue = (v.issues || []).length, nHard = v.hard == null ? nIssue : v.hard;
        foot.appendChild(el('span', 'badge ' + (nHard ? 'st-REJECTED' : (nIssue ? 'st-SUBMITTED' : (v.checked ? 'st-APPLIED' : 'st-SUBMITTED'))),
          nIssue ? '근거 대조 주의 ' + nIssue + '건' : (v.checked ? '근거 대조 통과 (' + v.checked + '줄)' : '근거 대조할 항목 없음')));
        foot.appendChild(el('span', 'badge ' + conf[0], conf[1]));
        foot.appendChild(el('span', 'hint', '근거 ' + turn.cards.length + '건 중 ' + turn.used.length + '건 사용 · ' + (a.model || '')));
        var copy = el('button', 'linklike', '복사'); copy.type = 'button';
        copy.addEventListener('click', function () { if (navigator.clipboard) navigator.clipboard.writeText(a.answer.replace(/\*\*/g, '')).then(function () { copy.textContent = '복사됨'; setTimeout(function () { copy.textContent = '복사'; }, 1500); }); });
        var save = el('button', 'linklike', '민원 Q&A로 저장'); save.type = 'button'; save.addEventListener('click', function () { saveToQna(turn); });
        foot.appendChild(copy); foot.appendChild(save); ai.appendChild(foot);
        ai.appendChild(el('p', 'hint', 'AI가 오른쪽 근거만 보고 정리한 답변입니다. 안내하기 전에 번호가 가리키는 근거를 확인하세요.'));
        showEvidence(turn);
        done();
      })
      .catch(function (e) { fail(e && e.message ? e.message : '요청을 처리하지 못했습니다.'); });
  }

  form.addEventListener('submit', function (e) { e.preventDefault(); ask(box.value); });
  box.addEventListener('keydown', function (e) {
    // 한글 조합 중의 Enter 는 글자 확정이므로 보내지 않는다.
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing && e.keyCode !== 229) { e.preventDefault(); ask(box.value); }
  });
  box.addEventListener('input', grow);
  root.addEventListener('click', function (e) {
    var s = e.target.getAttribute && e.target.getAttribute('data-sample');
    if (s) { box.value = s; grow(); box.focus(); }
  });
  var fresh = document.getElementById('chat-new');
  if (fresh) fresh.addEventListener('click', function () { location.reload(); });
  if (!box.disabled) box.focus();
})();
