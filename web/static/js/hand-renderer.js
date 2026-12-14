const unitName = u => ({SWORDMAN:'Swordsman', ARCHER:'Archer', WIZARD:'Wizard', RAM:'Ram'})[u.name];
const hand = byId('hand');

function drawHand(state, send) {
    for (const card of Array.from(hand.children)) {
        if (!state.handUnits.some(u => u.id === card.dataset.id)) card.remove();
    }
    state.handUnits.forEach((unit, index) => {
        let card = hand.children[index];
        const queued = unit.area === 'QUEUED';
        const selected = unit.id === state.selectedUnitId;
        if (!card) {
            card = document.createElement('button');
            card.dataset.id = unit.id;
            card.className = 'card';
            card.innerHTML = `
                <span>${unitName(unit)}</span>
                <i class="sprite ${unit.name}"></i>
                <small><b>♥</b> ${unit.hp} <svg><use href="#swords"/></svg> ${unit.rangedAtk || unit.meleeAtk}</small>
                <strong>Undo</strong>
                <svg><use href="#lock"/></svg>`;
            hand.append(card);
        }
        card.onclick = () => send(queued ? 'clear' : 'select', unit.id);
        card.disabled = !state.enableEndTurn || (!queued && !unit.selectable);
        card.classList.toggle('queued', queued);
        card.classList.toggle('locked', !unit.selectable && !queued && state.enableEndTurn);
        card.setAttribute('aria-pressed', selected);
        const stats = [unitName(unit), unit.hp + ' HP', unit.meleeAtk + ' melee'];
        if (unit.rangedAtk) stats.push(unit.rangedAtk + ' ranged', unit.range < 0 ? 'unlimited range' : 'range ' + unit.range);
        card.title = stats.concat(queued ? 'Click to undo' : unit.deployRestriction).join(' • ');
        card.setAttribute('aria-label', (queued ? 'Undo ' : '') + card.title);
        if (selected) card.scrollIntoView({block:'nearest',inline:'nearest'});
    });
    hand.classList.toggle('empty', !state.handUnits.length);
}

function instructions(state, count) {
    if (state.phase === 'WAITING_FOR_PLAYERS') return ['Multiplayer', 'Waiting for an opponent.'];
    if (state.phase === 'PROCESSING') return ['In battle', 'Units move and fight automatically.'];
    if (state.phase === 'FINISHED') return [byId('outcome').textContent, byId('reason').textContent];
    if (!state.enableEndTurn) return ['Turn ended', 'Waiting for your opponent.'];
    const unit = state.handUnits.find(u => u.id === state.selectedUnitId);
    if (unit) {
        const range = unit.range < 0 ? 'Unlimited range' : unit.range ? 'Range ' + unit.range : 'Melee only';
        return [unitName(unit), range + ' · Choose a glowing flag to deploy.'];
    }
    if (!state.handUnits.length) return ['No reserves', 'End your turn to advance.'];
    if (count && !state.handUnits.some(u => u.selectable)) return ['Ready for battle', 'End your turn or tap a queued card to undo.'];
    if (!state.handUnits.some(u => u.selectable)) return ['No open road', 'End your turn to advance.'];
    if (count) return ['Deploy another?', 'Choose a unit or end your turn.'];
    if (state.turnNo === 0) return ['Deploy units', 'Pick a unit for the side road. The main road opens in round 2.'];
    return ['Deploy units', 'Send units down the main road to hold the castle.'];
}
