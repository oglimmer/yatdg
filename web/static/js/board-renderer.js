// Stable elements let CSS interpolate movement between the server's 180 ms steps.
const Board = (() => {
    const map = byId('map');
    const pieces = new Map(), flags = new Map();
    const key = f => f.x + '_' + f.y;
    let castle;

    // Project the server's odd-row hexes with the player's main gate on the left.
    // The portrait layout turns both routes upright, keeping sprites upright too.
    function position(el, f, side) {
        const col = f.x + (Math.round(f.y) % 2) / 2;
        el.style.setProperty('--x', (side ? 18.5 - col : col) * 4.9 + 4.675 + '%');
        el.style.setProperty('--y', (side ? 4 - f.y : f.y - 4) * 10 + 50 + '%');
    }

    // The two flanking roads end one hex short of the enemy's main road.
    const bends = {'3_1': 120, '3_2': 120, '15_7': -60, '16_6': -60};
    const deadEnds = new Set(['2_3', '16_5']);

    function build(state, select) {
        for (const f of state.fields) {
            if (f.type === 'GRASS') continue;
            const mine = f.owner === state.playerIndex;
            const tile = document.createElement('div');
            tile.className = 'hex ' + f.type + (mine ? ' ally' : ' enemy');
            tile.dataset.road = f.y === 4 ? 'main' : 'side';
            position(tile, f, state.playerIndex);
            if (deadEnds.has(key(f))) {
                tile.classList.add('dead-end');
                tile.title = 'Side road ends here';
            }
            const direction = bends[key(f)] ?? (f.owner === 1 ? 180 : 0);
            tile.style.setProperty('--angle', (direction + state.playerIndex * 180) + 'deg');
            tile.innerHTML = '<div><i></i></div>';
            map.append(tile);
            if (f.type === 'CASTLE') {
                castle = document.createElement('div');
                castle.className = 'keep sprite CASTLE';
                position(castle, f, state.playerIndex);
                map.append(castle);
            }
            if (f.type !== 'DEPLOY') continue;
            const flag = document.createElement('button');
            flag.className = 'gate ' + (mine ? 'ally' : 'enemy');
            flag.dataset.road = tile.dataset.road;
            const name = f.road === 'MAINROAD' ? 'Main road' : 'Side road';
            flag.setAttribute('aria-label', (mine ? 'Deploy on ' : 'Enemy ') + name);
            flag.innerHTML = '<i class="flag"></i><span>' + name + '</span><svg><use href="#lock"/></svg>';
            flag.onclick = () => select('field_' + key(f));
            flags.set(key(f), flag);
            position(flag, f, state.playerIndex);
            map.append(flag);
        }
        // Trees sit between lanes, leaving each traversable hex visible.
        for (const [x,y,size] of [[0.8,1,1.8],[5.3,2.7,1.3],[13.2,2.5,1.6],[17.7,7,1.8],[12.6,5.6,1.2],[4.8,5.5,1.6]]) {
            const tree = document.createElement('div');
            tree.className = 'sprite TREES';
            tree.style.setProperty('--size', size);
            position(tree, {x,y}, state.playerIndex);
            map.prepend(tree);
        }
    }

    function update(state, select) {
        if (!castle) build(state, select);
        map.classList.toggle('moving', state.phase === 'PROCESSING');
        for (const f of state.fields) {
            if (f.type !== 'DEPLOY') continue;
            const flag = flags.get(key(f));
            const locked = f.road === 'MAINROAD' && !state.turnNo;
            const busy = state.units.some(u => key(u) === key(f));
            flag.disabled = !f.selectable;
            flag.classList.toggle('locked', locked);
            flag.classList.toggle('occupied', busy);
            flag.title = locked ? 'Opens in round 2' : flag.getAttribute('aria-label');
        }
        const owners = new Set(state.units.filter(u => u.x === 9 && u.y === 4).map(u => u.owner));
        castle.classList.toggle('held', owners.size > 0);
        castle.title = owners.size !== 1 ? 'Castle' : owners.has(state.playerIndex) ? 'You hold the castle' : 'Enemy castle';
        for (const [id, piece] of pieces) {
            if (state.units.some(u => u.id === id)) continue;
            pieces.delete(id);
            if (piece.classList.contains('queued')) piece.remove();
            else Combat.defeat(piece);
        }
        for (const u of state.units) {
            const mine = u.owner === state.playerIndex;
            let piece = pieces.get(u.id);
            if (!piece) {
                piece = document.createElement('div');
                piece.className = 'piece ' + (mine ? 'ally' : 'enemy');
                piece.innerHTML = '<i class="sprite ' + u.name + '"></i><span></span>';
                piece.dataset.unit = u.name;
                pieces.set(u.id, piece);
                map.append(piece);
            }
            piece.title = (mine ? 'Your ' : 'Enemy ') + unitName(u) + ' • ' + u.hp + '/' + u.maxHp + ' HP';
            piece.classList.toggle('queued', u.area === 'QUEUED');
            piece.classList.toggle('duel', state.units.some(v => v.id !== u.id && key(v) === key(u)));
            piece.style.setProperty('--hp', 100 * u.hp / u.maxHp + '%');
            position(piece, u, state.playerIndex);
        }
    }

    function battle(events, impactMs) {
        Combat.volley(events, pieces, impactMs);
    }
    return {update, battle};
})();
