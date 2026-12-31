(() => {
    // The exam and its review keep the original DOM order and question numbers.
    const tabs = document.getElementById('skillGroupTabs');
    const summary = document.getElementById('sectionSummary');
    const questions = Array.from(document.querySelectorAll('.question-wrapper, .question-review-box'));
    const palette = document.querySelectorAll('#questionGrid .question-palette-item');
    const sections = [
        ['VOCAB_GRAMMAR', 'Kiến thức ngôn ngữ', 'translate'],
        ['READING', 'Đọc hiểu', 'book'],
        ['LISTENING', 'Nghe hiểu', 'headphones']
    ];
    function groupOf(question) {
        const skill = question.dataset.skill;
        return skill === 'READING' || skill === 'LISTENING' ? skill : 'VOCAB_GRAMMAR';
    }
    for (const [group, label, icon] of sections) {
        const items = questions.filter(q => groupOf(q) === group);
        if (!items.length) continue;
        const tab = document.createElement('button');
        tab.type = 'button';
        tab.className = 'nav-link rounded-pill fw-semibold';
        const symbol = document.createElement('i');
        symbol.className = 'bi bi-' + icon + ' me-1';
        tab.append(symbol, label + ' (' + items.length + ')');
        tabs.append(tab);
        tab.addEventListener('click', () => {
            for (const button of tabs.children) {
                button.classList.toggle('active', button === tab);
                button.setAttribute('aria-pressed', String(button === tab));
            }
            questions.forEach((q, i) => {
                const visible = groupOf(q) === group;
                q.style.display = visible ? '' : 'none';
                if (palette[i]) palette[i].style.setProperty('display', visible ? 'flex' : 'none', 'important');
            });
        });
        if (summary) {
            const jump = document.createElement('button');
            jump.type = 'button';
            jump.className = 'btn btn-outline-primary text-start';
            jump.dataset.bsDismiss = 'modal';
            const modal = document.getElementById('confirmSubmitModal');
            modal.addEventListener('show.bs.modal', () => {
                const remaining = items.filter(q => !q.querySelector('input[type="radio"]:checked')).length;
                jump.textContent = label + ' · ' + remaining + ' câu chưa làm';
            });
            jump.addEventListener('click', () => {
                tab.click();
                modal.addEventListener('hidden.bs.modal', () => {
                    tab.focus();
                    tabs.scrollIntoView({block: 'center'});
                }, {once: true});
            });
            summary.append(jump);
        }
    }
    tabs.firstElementChild?.click();
})();
