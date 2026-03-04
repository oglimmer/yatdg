/**
 * Hand area renderer — shows units in the player's hand as DOM elements
 * inside a scrollable container.
 */
const HandRenderer = {
    container: null,
    units: [],
    selectedUnitId: null,
    onUnitClick: null,   // callback set by game-client

    init() {
        this.container = document.getElementById('hand-container');
    },

    resizeCanvas(boardHeight) {
        this.container.style.maxHeight = boardHeight + 'px';
    },

    setUnits(units) {
        this.units = units;
    },

    render() {
        const container = this.container;
        container.innerHTML = '';

        for (const u of this.units) {
            const isSelected = u.id === this.selectedUnitId;
            const isQueued = u.area === 'QUEUED';

            const card = document.createElement('div');
            card.className = 'hand-card';
            if (isSelected) card.classList.add('selected');
            if (isQueued) card.classList.add('queued');
            if (!u.selectable && !isSelected) card.classList.add('disabled');
            card.dataset.unitId = u.id;

            const dot = document.createElement('span');
            dot.className = 'hand-dot';
            dot.style.background = u.color;
            card.appendChild(dot);

            const info = document.createElement('span');
            info.className = 'hand-info';
            const nameEl = document.createElement('span');
            nameEl.className = 'hand-name';
            nameEl.textContent = u.name;
            info.appendChild(nameEl);
            const sub = document.createElement('span');
            sub.className = 'hand-sub';
            sub.textContent = isQueued ? 'Deploying...' : 'HP:' + u.hp + '/' + u.maxHp;
            if (isQueued) sub.classList.add('queued-text');
            info.appendChild(sub);
            card.appendChild(info);

            if (u.selectable || isSelected) {
                card.addEventListener('click', () => {
                    if (this.onUnitClick) this.onUnitClick(u);
                });
            }

            container.appendChild(card);
        }
    },

    getUnitAt() { return null; } // unused now, kept for compat
};
