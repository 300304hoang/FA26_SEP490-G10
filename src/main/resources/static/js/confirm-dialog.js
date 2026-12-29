// Pop-up xác nhận dùng chung, thay cho confirm()/alert() của trình duyệt.
//   <form data-confirm="Nội dung hỏi" data-confirm-title="Tiêu đề" data-confirm-ok="Tên nút" data-confirm-tone="danger|approve">
//   (đặt được trên cả nút submit), và <button data-notice="Thông báo" data-confirm-title="Tiêu đề">.
(function () {
    'use strict';
    if (window.jepsDialog) return;

    var modalEl = null;
    var onAccept = null;

    function build() {
        modalEl = document.createElement('div');
        modalEl.className = 'modal fade cs-modal cs-confirm';
        modalEl.tabIndex = -1;
        modalEl.setAttribute('aria-labelledby', 'csConfirmTitle');
        modalEl.innerHTML = '<div class="modal-dialog modal-dialog-centered"><div class="modal-content">'
            + '<div class="modal-header"><h2 class="modal-title" id="csConfirmTitle"></h2>'
            + '<button type="button" class="btn-close" data-bs-dismiss="modal" aria-label="Đóng"></button></div>'
            + '<div class="modal-body"><p class="mb-0"></p></div>'
            + '<div class="modal-footer"><button type="button" class="cs-btn" data-bs-dismiss="modal">Hủy</button>'
            + '<button type="button" class="cs-btn" data-accept></button></div></div></div>';
        document.body.appendChild(modalEl);
        modalEl.querySelector('[data-accept]').addEventListener('click', function () {
            var accept = onAccept;
            onAccept = null;
            bootstrap.Modal.getOrCreateInstance(modalEl).hide();
            if (accept) accept();
        });
        // Đóng pop-up này khi đang có pop-up khác mở bên dưới thì trang vẫn phải khóa cuộn.
        modalEl.addEventListener('hidden.bs.modal', function () {
            if (document.querySelector('.modal.show, #lessonModal')) document.body.classList.add('modal-open');
        });
    }

    function open(options, accept) {
        if (!window.bootstrap || !window.bootstrap.Modal) {
            if (!accept) window.alert(options.message);
            else if (window.confirm(options.message)) accept();
            return;
        }
        if (!modalEl) build();
        onAccept = accept || null;
        modalEl.querySelector('.modal-title').textContent = options.title || (accept ? 'Xác nhận' : 'Không thể thực hiện');
        modalEl.querySelector('.modal-body p').textContent = options.message;
        modalEl.querySelector('.modal-footer [data-bs-dismiss]').textContent = accept ? 'Hủy' : 'Đóng';
        var button = modalEl.querySelector('[data-accept]');
        button.hidden = !accept;
        button.textContent = options.ok || 'Đồng ý';
        button.className = 'cs-btn ' + ({ danger: 'cs-btn-danger-solid', approve: 'cs-btn-approve' }[options.tone] || 'cs-btn-primary');
        bootstrap.Modal.getOrCreateInstance(modalEl).show();
    }

    function optionsOf(element) {
        return {
            message: element.dataset.confirm || element.dataset.notice,
            title: element.dataset.confirmTitle,
            ok: element.dataset.confirmOk,
            tone: element.dataset.confirmTone
        };
    }

    document.addEventListener('submit', function (event) {
        var form = event.target;
        var submitter = event.submitter;
        if (event.defaultPrevented) return;
        if (form.dataset.confirmed === 'true') {
            delete form.dataset.confirmed;
            return;
        }
        var source = submitter && submitter.dataset.confirm ? submitter : (form.dataset.confirm ? form : null);
        if (!source) return;
        event.preventDefault();
        event.stopImmediatePropagation();
        open(optionsOf(source), function () {
            form.dataset.confirmed = 'true';
            form.requestSubmit(submitter || undefined);
            delete form.dataset.confirmed;
        });
    }, true);

    document.addEventListener('click', function (event) {
        var notice = event.target.closest('[data-notice]');
        if (notice) open(optionsOf(notice));
    });

    window.jepsDialog = { confirm: open, notice: function (message, title) { open({ message: message, title: title }); } };
})();
