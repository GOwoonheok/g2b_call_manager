// 근거 보기: 근거 카드의 "이 쪽 열기"를 작은 창(팝업)으로 띄우고, 보기 창에서는 화살표 키로 쪽을 넘긴다.
(function () {
  document.addEventListener('click', function (e) {
    var a = e.target.closest ? e.target.closest('a[data-popup]') : null;
    if (!a) return;
    var w = Math.min(1100, screen.availWidth - 40), h = Math.min(1000, screen.availHeight - 60);
    var win = window.open(a.href, 'ppsViewer', 'popup=yes,width=' + w + ',height=' + h + ',left=' + Math.max(0, (screen.availWidth - w) / 2) + ',top=20,resizable=yes,scrollbars=yes');
    if (win) { e.preventDefault(); win.focus(); }   // 팝업이 막히면 새 탭으로 열리게 그대로 둔다
  });
  document.addEventListener('keydown', function (e) {
    if (e.altKey || e.ctrlKey || e.metaKey || /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName)) return;
    var id = e.key === 'ArrowLeft' || e.key === 'PageUp' ? 'prev' : (e.key === 'ArrowRight' || e.key === 'PageDown' ? 'next' : null);
    var a = id && document.getElementById(id);
    if (a) { e.preventDefault(); location.href = a.href; }
  });
})();
