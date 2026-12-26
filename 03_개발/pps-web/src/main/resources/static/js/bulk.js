// 표 머리의 '모두 고르기' 체크박스: 같은 표 안의, 고를 수 있는 체크박스를 한꺼번에 켜고 끈다.
document.addEventListener('change', function (e) {
  var el = e.target;
  if (!el.matches || !el.matches('input[data-checkall]')) return;
  var table = el.closest('table');
  if (!table) return;
  table.querySelectorAll('tbody input[type=checkbox]:not(:disabled)').forEach(function (c) { c.checked = el.checked; });
});
