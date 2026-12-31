// JLPP Platform Main Scripts
document.addEventListener('DOMContentLoaded', () => {
    // Flashcard Flip Listener
    document.querySelectorAll('.flashcard-inner').forEach(card => {
        card.addEventListener('click', () => {
            card.classList.toggle('is-flipped');
        });
    });

    // Option Selection Listener for Exams & Quizzes
    document.querySelectorAll('.option-item').forEach(option => {
        option.addEventListener('click', function() {
            const radio = this.querySelector('input[type="radio"]');
            if (radio) {
                radio.checked = true;
                const parent = this.closest('.question-box');
                if (parent) {
                    parent.querySelectorAll('.option-item').forEach(opt => opt.classList.remove('selected'));
                }
                this.classList.add('selected');
            }
        });
    });

    // Auto-dismiss Alerts after 5s
    const alerts = document.querySelectorAll('.alert-dismissible');
    alerts.forEach(alert => {
        setTimeout(() => {
            try {
                const bsAlert = bootstrap.Alert.getOrCreateInstance(alert);
                bsAlert.close();
            } catch(e) {}
        }, 5000);
    });

    // Auto-initialize standard table paginations
    if (document.querySelector('.order-row')) {
        initTablePagination({
            rowsSelector: '.order-row',
            navSelector: '#ordersPageNav',
            infoSelector: '#ordersPageInfo',
            pageSize: 5,
            itemName: 'đơn hàng'
        });
    }
});

// Universal Table Client-Side Pagination
window.initTablePagination = function(config) {
    const rows = document.querySelectorAll(config.rowsSelector);
    const nav = document.querySelector(config.navSelector);
    const info = document.querySelector(config.infoSelector);
    const pageSize = config.pageSize || 5;
    const itemName = config.itemName || 'mục';

    if (!rows || rows.length === 0 || !nav) {
        return;
    }

    const totalRows = rows.length;
    const totalPages = Math.max(1, Math.ceil(totalRows / pageSize));

    function renderPage(page) {
        if (page < 1) page = 1;
        if (page > totalPages) page = totalPages;

        const startIdx = (page - 1) * pageSize;
        const endIdx = Math.min(startIdx + pageSize, totalRows);

        rows.forEach((row, idx) => {
            row.style.display = (idx >= startIdx && idx < endIdx) ? '' : 'none';
        });

        if (info) {
            info.innerHTML = `Hiển thị <strong>${totalRows > 0 ? startIdx + 1 : 0} - ${endIdx}</strong> trong tổng số <strong>${totalRows}</strong> ${itemName}`;
        }

        // Render pagination buttons
        nav.innerHTML = '';

        // Previous button
        const prevLi = document.createElement('li');
        prevLi.className = `page-item ${page === 1 ? 'disabled' : ''}`;
        prevLi.innerHTML = `<a class="page-link" href="javascript:void(0)" aria-label="Trước">&laquo;</a>`;
        if (page > 1) {
            prevLi.querySelector('a').addEventListener('click', (e) => {
                e.preventDefault();
                renderPage(page - 1);
            });
        }
        nav.appendChild(prevLi);

        // Page numbers
        for (let i = 1; i <= totalPages; i++) {
            const li = document.createElement('li');
            li.className = `page-item ${i === page ? 'active' : ''}`;
            li.innerHTML = `<a class="page-link" href="javascript:void(0)">${i}</a>`;
            if (i !== page) {
                li.querySelector('a').addEventListener('click', (e) => {
                    e.preventDefault();
                    renderPage(i);
                });
            }
            nav.appendChild(li);
        }

        // Next button
        const nextLi = document.createElement('li');
        nextLi.className = `page-item ${page === totalPages ? 'disabled' : ''}`;
        nextLi.innerHTML = `<a class="page-link" href="javascript:void(0)" aria-label="Sau">&raquo;</a>`;
        if (page < totalPages) {
            nextLi.querySelector('a').addEventListener('click', (e) => {
                e.preventDefault();
                renderPage(page + 1);
            });
        }
        nav.appendChild(nextLi);
    }

    renderPage(1);
};

/**
 * Context-aware DOMPurify-equivalent HTML sanitizer using browser DOMParser allowlist.
 * Preserves Japanese ruby annotations (<ruby>/<rt>/<rp>) and basic formatting while stripping
 * executable tags, inline event handlers, style attributes, and unsafe URI schemes.
 */
window.sanitizeSafeHtml = function (dirtyHtml) {
    if (!dirtyHtml) {
        return '';
    }
    const allowedTags = new Set([
        'RUBY', 'RT', 'RP', 'RB', 'RTC',
        'B', 'STRONG', 'I', 'EM', 'U', 'S', 'DEL', 'INS', 'MARK', 'SMALL', 'SUB', 'SUP',
        'BR', 'HR', 'P', 'DIV', 'SPAN', 'UL', 'OL', 'LI', 'BLOCKQUOTE', 'CODE', 'PRE',
        'H1', 'H2', 'H3', 'H4', 'H5', 'H6',
        'TABLE', 'THEAD', 'TBODY', 'TFOOT', 'TR', 'TH', 'TD',
        'A', 'IMG'
    ]);
    const dropBodyTags = new Set([
        'SCRIPT', 'STYLE', 'IFRAME', 'OBJECT', 'EMBED', 'APPLET',
        'SVG', 'MATH', 'FORM', 'INPUT', 'BUTTON', 'TEXTAREA', 'SELECT', 'OPTION',
        'TEMPLATE', 'NOSCRIPT', 'TITLE', 'BASE', 'META', 'LINK'
    ]);
    const doc = new DOMParser().parseFromString(String(dirtyHtml), 'text/html');
    const cleanNode = (node) => {
        const children = Array.from(node.childNodes);
        for (const child of children) {
            if (child.nodeType === Node.COMMENT_NODE) {
                child.remove();
                continue;
            }
            if (child.nodeType !== Node.ELEMENT_NODE) {
                continue;
            }
            const tag = child.tagName ? child.tagName.toUpperCase() : '';
            if (dropBodyTags.has(tag)) {
                child.remove();
                continue;
            }
            cleanNode(child);
            if (!allowedTags.has(tag)) {
                while (child.firstChild) {
                    node.insertBefore(child.firstChild, child);
                }
                child.remove();
                continue;
            }
            const attrs = Array.from(child.attributes);
            for (const attr of attrs) {
                const name = attr.name.toLowerCase();
                const val = attr.value || '';
                if (name.startsWith('on') || name === 'style' || name === 'srcdoc') {
                    child.removeAttribute(attr.name);
                    continue;
                }
                if (tag === 'A' && name === 'href') {
                    const trimmed = val.trim().toLowerCase();
                    if (!(trimmed.startsWith('https://') || trimmed.startsWith('http://') || trimmed.startsWith('/'))) {
                        child.removeAttribute(attr.name);
                    }
                    continue;
                }
                if (tag === 'IMG' && name === 'src') {
                    const trimmed = val.trim().toLowerCase();
                    if (!(trimmed.startsWith('https://') || trimmed.startsWith('http://') || trimmed.startsWith('/'))) {
                        child.removeAttribute(attr.name);
                    }
                    continue;
                }
                if (!['class', 'lang', 'dir', 'alt', 'title', 'target', 'colspan', 'rowspan'].includes(name)) {
                    child.removeAttribute(attr.name);
                }
            }
            if (tag === 'A' && child.getAttribute('target') === '_blank') {
                child.setAttribute('rel', 'noopener noreferrer');
            }
        }
    };
    if (doc.body) {
        cleanNode(doc.body);
        return doc.body.innerHTML;
    }
    return '';
};

// Web Speech may publish its voice list asynchronously or never expose it on mobile.
(() => {
    let request = 0;
    let warned = false;
    function warn(message) {
        if (warned) return;
        warned = true;
        const notice = document.createElement('div');
        notice.className = 'alert alert-warning shadow position-fixed top-0 start-50 translate-middle-x mt-3';
        notice.style.cssText = 'z-index:1100;width:min(95vw,26rem);pointer-events:none';
        notice.setAttribute('role', 'status');
        notice.textContent = message;
        document.body.append(notice);
        setTimeout(() => notice.remove(), 5000);
    }

    window.speakJapanese = function (text, rate = 0.85) {
        if (!text) return false;
        const id = ++request;
        const synth = window.speechSynthesis;
        const failed = () => {
            if (id === request) warn('Không thể phát âm tiếng Nhật trên thiết bị này.');
        };
        if (!synth || !window.SpeechSynthesisUtterance) {
            failed();
            return false;
        }
        let wait;
        function speak() {
            clearTimeout(wait);
            synth.removeEventListener?.('voiceschanged', ready);
            if (id !== request) return;
            try {
                const voices = synth.getVoices();
                const voice = voices.find(v => /^ja([-_]|$)/i.test(v.lang));
                if (!voice && voices.length) {
                    warn('Thiết bị chưa có giọng đọc tiếng Nhật.');
                    return;
                }
                const utterance = new SpeechSynthesisUtterance(String(text));
                if (voice) utterance.voice = voice;
                utterance.lang = voice?.lang || 'ja-JP';
                utterance.rate = rate;
                const timeout = setTimeout(failed, 4000);
                utterance.onstart = utterance.onend = () => clearTimeout(timeout);
                utterance.onerror = event => {
                    clearTimeout(timeout);
                    if (!['canceled', 'interrupted'].includes(event.error)) failed();
                };
                synth.speak(utterance);
            } catch (error) {
                failed();
            }
        }
        function ready() {
            if (synth.getVoices().length) speak();
        }
        try {
            synth.cancel();
            if (synth.getVoices().length) speak();
            else {
                synth.addEventListener?.('voiceschanged', ready);
                wait = setTimeout(speak, 750);
            }
            return true;
        } catch (error) {
            failed();
            return false;
        }
    };
})();
