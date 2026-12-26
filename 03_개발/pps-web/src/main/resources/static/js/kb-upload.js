// 자료 올리기 진행률(%)과, 올린 뒤 처리(추출·청킹·임베딩) 진행률을 보여 준다.
(function () {
  'use strict';
  function el(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
  function size(b) { return b >= 1048576 ? (b / 1048576).toFixed(1) + 'MB' : Math.max(1, Math.round(b / 1024)) + 'KB'; }

  // 1) 올리기: data-upload 가 붙은 폼을 가로채 전송량을 % 로 보여 준다.
  Array.prototype.forEach.call(document.querySelectorAll('form[data-upload]'), function (form) {
    form.addEventListener('submit', function (ev) {
      if (!window.FormData || !window.XMLHttpRequest) return;            // 지원하지 않으면 원래대로 보낸다
      ev.preventDefault();
      var box = form.querySelector('.upbox');
      if (!box) { box = el('div', 'upbox'); form.appendChild(box); }
      box.textContent = '';
      var bar = el('progress'); bar.max = 100; bar.value = 0;
      var label = el('span', 'uppct', '0%'), note = el('span', 'hint', '올리는 중…');
      box.appendChild(bar); box.appendChild(label); box.appendChild(note);
      var buttons = form.querySelectorAll('button'); Array.prototype.forEach.call(buttons, function (b) { b.disabled = true; });
      var xhr = new XMLHttpRequest();
      xhr.open('POST', form.action);
      xhr.upload.addEventListener('progress', function (e) {
        if (!e.lengthComputable) return;
        var pct = Math.floor(e.loaded / e.total * 100);
        bar.value = pct; label.textContent = pct + '%';
        note.textContent = pct < 100 ? size(e.loaded) + ' / ' + size(e.total) + ' 올리는 중…' : '다 올렸습니다. 서버에서 등록하는 중…';
      });
      function fail(msg) { note.textContent = msg; note.className = 'msg err'; Array.prototype.forEach.call(buttons, function (b) { b.disabled = false; }); }
      xhr.addEventListener('load', function () {
        if (xhr.status >= 200 && xhr.status < 400 && xhr.responseURL) { bar.value = 100; label.textContent = '100%'; location.href = xhr.responseURL; }
        else fail(xhr.status === 413 ? '파일이 너무 큽니다(100MB 까지).' : '올리지 못했습니다(' + xhr.status + '). 다시 시도하세요.');
      });
      xhr.addEventListener('error', function () { fail('연결이 끊겨 올리지 못했습니다. 다시 시도하세요.'); });
      xhr.addEventListener('abort', function () { fail('올리기를 취소했습니다.'); });
      xhr.send(new FormData(form));
    });
  });

  // 2) 처리 진행: #job-progress 가 있으면 몇 초마다 물어 % 를 고친다. 끝나면 화면을 새로 고친다.
  // 3) 목록: 처리 중인 작업이 있으면 몇 초마다 목록을 새로 고친다.
  var ar = document.getElementById('auto-reload');
  if (ar) setTimeout(function () { location.reload(); }, (Number(ar.getAttribute('data-sec')) || 5) * 1000);

  var jp = document.getElementById('job-progress');
  if (jp) {
    var url = jp.getAttribute('data-url'), bar = jp.querySelector('progress'), pct = jp.querySelector('.uppct'), txt = jp.querySelector('.jobtxt'), steps = jp.querySelector('.jobsteps');
    var STAGE = { upload: '받기', extract: '글 뽑기', mask: '개인정보 가리기', chunk: '나누기(청킹)', embed: '임베딩', store: '벡터 DB 저장', 'switch': '검색 전환' };
    var STATUS = { scheduled: '밤 처리 대기', queued: '처리 대기', running: '처리 중', done: '완료', failed: '실패', cancelled: '취소됨' };
    var seenActive = false;
    var tick = function () {
      fetch(url, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } }).then(function (r) { return r.ok ? r.json() : null; }).then(function (j) {
        if (!j || j.error) { setTimeout(tick, 10000); return; }
        var p = Math.max(0, Math.min(100, Number(j.progress) || 0));
        bar.value = p; pct.textContent = p + '%';
        txt.textContent = (STATUS[j.status] || j.status || '') + (j.stage ? ' · ' + (STAGE[j.stage] || j.stage) : '');
        steps.textContent = '';
        (j.steps || []).forEach(function (s) {                           // 작업 상세의 단계 표도 함께 고친다
          var c = document.querySelector('[data-step-pct="' + s.stage + '"]'), m = document.querySelector('[data-step-msg="' + s.stage + '"]');
          if (c) c.textContent = (Number(s.progress) || 0) + '%';
          if (m && s.message != null) m.textContent = s.message;
        });
        (j.steps || []).forEach(function (s) { steps.appendChild(el('span', 'badge ' + (s.status === 'done' ? 'st-APPLIED' : s.status === 'failed' ? 'st-REJECTED' : 'st-SUBMITTED'), (STAGE[s.stage] || s.stage) + ' ' + (Number(s.progress) || 0) + '%')); });
        var active = j.status === 'running' || j.status === 'queued';
        if (active) seenActive = true;
        if (active) setTimeout(tick, 3000);
        else if (j.status === 'scheduled') setTimeout(tick, 30000);
        else if (seenActive) location.reload();                         // 처리 중이던 것이 끝났다: 결과(청크 수 등)를 다시 보여 준다
      }).catch(function () { setTimeout(tick, 10000); });
    };
    tick();
  }
})();
