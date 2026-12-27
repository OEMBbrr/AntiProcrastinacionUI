document.addEventListener('DOMContentLoaded', () => {
    const grid = document.getElementById('calendar-grid');
    const monthTitle = document.getElementById('month-title');
    const modal = document.getElementById('task-modal');
    
    // Buttons
    const btnBack = document.getElementById('btn-back');
    const btnPrev = document.getElementById('btn-prev-month');
    const btnNext = document.getElementById('btn-next-month');
    const btnToday = document.getElementById('btn-today');
    
    // Form
    const inputId = document.getElementById('task-id');
    const inputDate = document.getElementById('task-date');
    const inputText = document.getElementById('task-text');
    const inputTime = document.getElementById('task-time');
    const inputDesc = document.getElementById('task-desc');
    const inputPriority = document.getElementById('task-priority');
    const colorSwatches = document.querySelectorAll('.color-swatch');
    let selectedColor = '#0366d6';

    const btnSave = document.getElementById('btn-save-task');
    const btnDelete = document.getElementById('btn-delete-task');
    const btnCancel = document.getElementById('btn-cancel-modal');
    const btnClose = document.getElementById('btn-close-modal');

    let currentDate = new Date();
    let tasksCache = [];
    let selectedTaskIds = new Set();
    let selectedDates = [];
    let lastSelectedDate = null;
    let clipboardBlocks = null; // blocks copied from calendar days
    const btnCopySelected = document.getElementById('btn-copy-selected');
    const btnOpenPlanner = document.getElementById('btn-open-planner');
    const selectedCount = document.getElementById('selected-count');
    const btnMenu = document.getElementById('btn-menu');
    const calDropdown = document.getElementById('cal-dropdown');
    const btnDdCopy = document.getElementById('btn-dd-copy');
    const btnDdPaste = document.getElementById('btn-dd-paste');

    // Dark Mode Theme
    function applyTheme(dark) {
        document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
    }
    chrome.storage.local.get(['darkModeEnabled'], (res) => {
        applyTheme(!!res.darkModeEnabled);
    });
    chrome.storage.onChanged.addListener((changes) => {
        if (changes.darkModeEnabled) {
            applyTheme(changes.darkModeEnabled.newValue);
        }
    });

    // Initialize
    btnBack.addEventListener('click', () => { window.location.href = 'notes.html'; });

    function resetSelection() {
        selectedDates = [];
        lastSelectedDate = null;
        selectedTaskIds.clear();
        btnCopySelected.classList.add('hidden');
        btnOpenPlanner.classList.add('hidden');
        selectedCount.classList.remove('visible');
        selectedCount.textContent = '';
        calDropdown.classList.remove('open');
    }
    
    btnPrev.addEventListener('click', () => {
        resetSelection();
        currentDate.setMonth(currentDate.getMonth() - 1);
        renderCalendar();
    });
    
    btnNext.addEventListener('click', () => {
        resetSelection();
        currentDate.setMonth(currentDate.getMonth() + 1);
        renderCalendar();
    });
    
    btnToday.addEventListener('click', () => {
        resetSelection();
        currentDate = new Date();
        renderCalendar();
    });

    colorSwatches.forEach(swatch => {
        swatch.addEventListener('click', (e) => {
            colorSwatches.forEach(s => s.classList.remove('active'));
            e.currentTarget.classList.add('active');
            selectedColor = e.currentTarget.getAttribute('data-color');
        });
    });

    btnCopySelected.addEventListener('click', () => {
        if (selectedTaskIds.size === 0) return;
        const tasksToCopy = tasksCache.filter(t => selectedTaskIds.has(t.id));
        if (tasksToCopy.length === 0) {
            selectedTaskIds.clear();
            btnCopySelected.classList.add('hidden');
            return;
        }
        let copied = 0;
        tasksToCopy.forEach(task => {
            const newTask = {
                action: 'addCalendarTask',
                date: task.date,
                time: task.time || '',
                desc: task.desc || '',
                priority: task.priority || 'none',
                text: task.text,
                color: task.color || '#0366d6'
            };
            chrome.runtime.sendMessage(newTask, () => {
                copied++;
                if (copied === tasksToCopy.length) {
                    selectedTaskIds.clear();
                    btnCopySelected.classList.add('hidden');
                    loadTasks();
                }
            });
        });
    });

    function updateOpenPlannerBtn() {
        const n = selectedDates.length;
        btnOpenPlanner.classList.toggle('hidden', n < 2);
        selectedCount.classList.toggle('visible', n >= 2);
        if (n >= 2) {
            selectedCount.textContent = `${n} días`;
        } else {
            selectedCount.textContent = '';
        }
        // Update dropdown item states
        btnDdCopy.classList.toggle('disabled', n === 0);
    }

    btnOpenPlanner.addEventListener('click', () => {
        if (selectedDates.length < 2) return;
        const sorted = [...selectedDates].sort();
        window.location.href = `day_planner.html?dates=${sorted.join(',')}`;
    });

    function escapeHtml(str) {
        if (!str) return '';
        const div = document.createElement('div');
        div.textContent = str;
        return div.innerHTML;
    }

    function loadTasks() {
        renderCalendar(); // Render immediately to prevent blank screen
        try {
            chrome.runtime.sendMessage({ action: 'getCalendar' }, (res) => {
                if (chrome.runtime.lastError) {
                    console.error(chrome.runtime.lastError);
                    return;
                }
                if (res && res.success) {
                    tasksCache = res.tasks || [];
                    renderCalendar();
                }
            });
        } catch (e) {
            console.error(e);
        }
    }

    function renderCalendar() {
        grid.innerHTML = '';
        
        const year = currentDate.getFullYear();
        const month = currentDate.getMonth();
        
        const firstDay = new Date(year, month, 1);
        const lastDay = new Date(year, month + 1, 0);
        
        // Month title
        const monthNames = ["Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"];
        monthTitle.textContent = `${monthNames[month]} ${year}`;
        
        // Calculate days to show
        let startDayOfWeek = firstDay.getDay(); // 0 is Sunday
        const startDate = new Date(firstDay);
        startDate.setDate(startDate.getDate() - startDayOfWeek); // Backtrack to Sunday
        
        const today = new Date();
        
        // Render 42 cells (6 weeks)
        for (let i = 0; i < 42; i++) {
            const cellDate = new Date(startDate);
            cellDate.setDate(startDate.getDate() + i);
            
            const isCurrentMonth = cellDate.getMonth() === month;
            const isToday = cellDate.getDate() === today.getDate() && cellDate.getMonth() === today.getMonth() && cellDate.getFullYear() === today.getFullYear();
            
            // Format YYYY-MM-DD
            const y = cellDate.getFullYear();
            const m = String(cellDate.getMonth() + 1).padStart(2, '0');
            const d = String(cellDate.getDate()).padStart(2, '0');
            const dateStr = `${y}-${m}-${d}`;
            
            const cell = document.createElement('div');
            cell.className = `day-cell ${isCurrentMonth ? '' : 'other-month'} ${isToday ? 'today' : ''}`;
            cell.setAttribute('data-date', dateStr);
            
            const numDiv = document.createElement('div');
            numDiv.className = 'day-num';
            numDiv.textContent = cellDate.getDate();
            cell.appendChild(numDiv);
            
            // Render tasks for this date
            const dayTasks = tasksCache.filter(t => t.date === dateStr);
            // Sort by time
            dayTasks.sort((a, b) => (a.time || '24:00').localeCompare(b.time || '24:00'));
            
            dayTasks.forEach(task => {
                const chip = document.createElement('div');
                chip.className = `task-chip priority-${task.priority || 'none'}`;
                chip.style.background = task.color || '#0366d6';
                chip.setAttribute('data-id', task.id);
                chip.setAttribute('title', task.desc || '');
                
                let timeHtml = '';
                if (task.time) {
                    timeHtml = `<span class="task-time">${task.time}</span>`;
                }
                let priorityIcon = '';
                if (task.priority === 'high') priorityIcon = '↑ ';
                if (task.priority === 'low') priorityIcon = '↓ ';

                chip.innerHTML = `${timeHtml}<span class="task-text">${priorityIcon}${escapeHtml(task.text)}</span>`;
                
                // Prevent cell click when clicking task
                chip.addEventListener('click', (e) => {
                    e.stopPropagation();
                    if (e.ctrlKey || e.metaKey) {
                        if (selectedTaskIds.has(task.id)) {
                            selectedTaskIds.delete(task.id);
                            chip.classList.remove('selected');
                        } else {
                            selectedTaskIds.add(task.id);
                            chip.classList.add('selected');
                        }
                        btnCopySelected.classList.toggle('hidden', selectedTaskIds.size === 0);
                    } else {
                        openModal(task, dateStr);
                    }
                });
                
                cell.appendChild(chip);
            });
            
            cell.addEventListener('click', (e) => {
                if (e.ctrlKey || e.metaKey) {
                    e.preventDefault();
                    const idx = selectedDates.indexOf(dateStr);
                    if (idx >= 0) {
                        selectedDates.splice(idx, 1);
                        cell.classList.remove('selected');
                    } else {
                        selectedDates.push(dateStr);
                        cell.classList.add('selected');
                    }
                    lastSelectedDate = dateStr;
                    updateOpenPlannerBtn();
                } else if (e.shiftKey && lastSelectedDate) {
                    e.preventDefault();
                    const cells = grid.querySelectorAll('.day-cell');
                    const allDates = Array.from(cells).map(c => c.getAttribute('data-date'));
                    const startIdx = allDates.indexOf(lastSelectedDate);
                    const endIdx = allDates.indexOf(dateStr);
                    if (startIdx >= 0 && endIdx >= 0) {
                        const from = Math.min(startIdx, endIdx);
                        const to = Math.max(startIdx, endIdx);
                        selectedDates = [];
                        cells.forEach(c => c.classList.remove('selected'));
                        for (let j = from; j <= to; j++) {
                            const d = allDates[j];
                            selectedDates.push(d);
                            cells[j].classList.add('selected');
                        }
                    }
                    lastSelectedDate = dateStr;
                    updateOpenPlannerBtn();
                } else {
                    selectedDates = [];
                    selectedTaskIds.clear();
                    btnCopySelected.classList.add('hidden');
                    grid.querySelectorAll('.day-cell.selected').forEach(c => c.classList.remove('selected'));
                    grid.querySelectorAll('.task-chip.selected').forEach(c => c.classList.remove('selected'));
                    lastSelectedDate = dateStr;
                    updateOpenPlannerBtn();
                    window.location.href = `day_planner.html?date=${dateStr}`;
                }
            });
            
            grid.appendChild(cell);
        }

        grid.querySelectorAll('.day-cell').forEach(c => {
            if (selectedDates.includes(c.getAttribute('data-date'))) c.classList.add('selected');
        });
        grid.querySelectorAll('.task-chip').forEach(c => {
            if (selectedTaskIds.has(c.getAttribute('data-id'))) c.classList.add('selected');
        });
    }

    function openModal(task, dateStr) {
        modal.classList.remove('hidden');
        if (task) {
            document.getElementById('modal-title').textContent = 'Editar Tarea';
            inputId.value = task.id;
            inputDate.value = task.date;
            inputText.value = task.text;
            inputTime.value = task.time || '';
            inputDesc.value = task.desc || '';
            inputPriority.value = task.priority || 'none';
            selectedColor = task.color || '#0366d6';
            btnDelete.classList.remove('hidden');
        } else {
            document.getElementById('modal-title').textContent = 'Añadir Tarea';
            inputId.value = '';
            inputDate.value = dateStr;
            inputText.value = '';
            inputTime.value = '';
            inputDesc.value = '';
            inputPriority.value = 'none';
            selectedColor = '#0366d6';
            btnDelete.classList.add('hidden');
        }
        
        colorSwatches.forEach(s => {
            if (s.getAttribute('data-color') === selectedColor) s.classList.add('active');
            else s.classList.remove('active');
        });
        
        setTimeout(() => inputText.focus(), 100);
    }

    function closeModal() {
        modal.classList.add('hidden');
    }

    btnCancel.addEventListener('click', closeModal);
    btnClose.addEventListener('click', closeModal);
    modal.addEventListener('click', (e) => {
        if (e.target === modal) closeModal();
    });

    btnSave.addEventListener('click', () => {
        const text = inputText.value.trim();
        if (!text) return;
        
        const payload = {
            action: 'addCalendarTask',
            date: inputDate.value,
            time: inputTime.value,
            desc: inputDesc.value,
            priority: inputPriority.value,
            text: text,
            color: selectedColor
        };

        
        if (inputId.value) {
            // Edit is delete + add (simplified)
            chrome.runtime.sendMessage({ action: 'deleteCalendarTask', taskId: inputId.value }, () => {
                chrome.runtime.sendMessage(payload, () => {
                    closeModal();
                    loadTasks();
                });
            });
        } else {
            chrome.runtime.sendMessage(payload, () => {
                closeModal();
                loadTasks();
            });
        }
    });

    btnDelete.addEventListener('click', () => {
        if (!inputId.value) return;
        if (confirm('¿Eliminar esta tarea?')) {
            chrome.runtime.sendMessage({ action: 'deleteCalendarTask', taskId: inputId.value }, () => {
                closeModal();
                loadTasks();
            });
        }
    });

    // --- Dropdown menu ---
    btnMenu.addEventListener('click', (e) => {
        e.stopPropagation();
        calDropdown.classList.toggle('open');
    });
    document.addEventListener('click', () => { calDropdown.classList.remove('open'); });

    // Copy selected dates' blocks to clipboard
    btnDdCopy.addEventListener('click', () => {
        if (selectedDates.length === 0) return;
        calDropdown.classList.remove('open');
        const sorted = [...selectedDates].sort();
        let loaded = 0;
        const allBlocks = [];
        sorted.forEach(d => {
            chrome.runtime.sendMessage({ action: 'getDayPlanner', date: d }, (res) => {
                loaded++;
                if (res && res.success && res.blocks) {
                    res.blocks.filter(b => b && b.id && b.id !== '__lockmode__').forEach(b => {
                        if (!allBlocks.find(x => x.id === b.id)) allBlocks.push(JSON.parse(JSON.stringify(b)));
                    });
                }
                if (loaded === sorted.length) {
                    clipboardBlocks = allBlocks;
                    btnDdPaste.classList.remove('disabled');
                }
            });
        });
    });

    // Paste clipboard blocks into all selected dates
    btnDdPaste.addEventListener('click', () => {
        if (!clipboardBlocks || clipboardBlocks.length === 0 || selectedDates.length === 0) return;
        calDropdown.classList.remove('open');
        const sorted = [...selectedDates].sort();
        let saved = 0;
        sorted.forEach(d => {
            chrome.runtime.sendMessage({ action: 'getDayPlanner', date: d }, (res) => {
                const existing = (res && res.blocks) ? res.blocks.filter(b => b && b.id && b.id !== '__lockmode__') : [];
                clipboardBlocks.forEach(cb => {
                    const newBlock = JSON.parse(JSON.stringify(cb));
                    newBlock.id = 'w_' + Date.now() + '_' + Math.random().toString(36).slice(2, 6);
                    existing.push(newBlock);
                });
                chrome.runtime.sendMessage({
                    action: 'saveDayPlanner',
                    date: d,
                    blocks: existing,
                    lockMode: false
                }, () => {
                    saved++;
                    if (saved === sorted.length) loadTasks();
                });
            });
        });
    });

    // --- Paste blocks toggle state ---
    btnDdPaste.classList.add('disabled');

    // "Susurrito" SSE instantáneo: recarga tareas y puntos de calendario sin sondeo
    chrome.runtime.onMessage.addListener((msg) => {
        if (msg && msg.action === 'syncWhisper' && (msg.scope === 'apCalendar' || msg.scope === 'apPlanner')) {
            loadTasks();
        }
    });

    // Initial load
    loadTasks();
});
