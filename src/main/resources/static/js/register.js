// Показывает поля заявки тренера, когда отмечено «Я тренер».
(function () {
  var box = document.getElementById('trainer');
  var panel = document.getElementById('trainer-fields');
  if (!box || !panel) return;
  function sync() { panel.classList.toggle('d-none', !box.checked); }
  box.addEventListener('change', sync);
  sync();
})();
