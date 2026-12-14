(() => {
    const end = byId('endTurnBtn'), notice = byId('notice');
    const invite = byId('invite'), result = byId('result');
    let socket, state, reconnect, retries = 0;
    invite.value = location.origin + '/?join=' + GAME_ID;
    byId('copy').onclick = async () => {
        try {
            await navigator.clipboard.writeText(invite.value);
            byId('copy').textContent = 'Copied!';
        } catch {
            invite.select();
            byId('copy').textContent = 'Select and copy the link above';
        }
    };
    invite.onclick = () => invite.select();

    function send(type, uiElementId) {
        if (socket.readyState !== WebSocket.OPEN || !state.enableEndTurn) return;
        socket.send(JSON.stringify({type, uiElementId}));
        if (type === 'endturn') end.disabled = true;
    }

    function finish(s) {
        try {
            if (JSON.parse(storage.get(saveKey))?.gameId === GAME_ID) storage.remove(saveKey);
        } catch {}
        const win = s.winnerPlayerId === PLAYER_ID, draw = !s.winnerPlayerId;
        byId('outcome').textContent = draw ? 'Draw' : win ? 'Victory!' : 'Defeat';
        byId('reason').textContent = draw ? 'Neither army held the castle alone.' :
            win ? 'You held the castle.' : 'Your opponent held the castle.';
        byId('results').textContent = 'You ' + s.myScore + '  /  ' + byId('opponent').textContent + ' ' + s.opponentScore;
        byId('again').action = s.vsComputer ? '/games/vs-computer' : '/games';
        if (!s.vsComputer) byId('again').querySelector('button').textContent = 'Create New Game';
        byId('guide').close();
        result.showModal();
        cue(...(win ? [392,523,659,784,1046] : [392,330,294,262]));
    }

    function status(message) {
        notice.hidden = !message;
        notice.textContent = message;
    }

    function apply(s) {
        const previous = state;
        state = s;
        const finished = s.phase === 'FINISHED';
        const waiting = s.phase === 'WAITING_FOR_PLAYERS';
        byId('waiting').hidden = !waiting;
        status(!waiting && !finished && !s.opponentConnected ? 'Opponent disconnected' : '');
        byId('my-score').textContent = s.myScore;
        byId('opp-score').textContent = s.opponentScore;
        byId('opponent').textContent = s.vsComputer ? 'Computer' : 'Opponent';
        if (previous?.turnNo !== s.turnNo) {
            byId('round').textContent = 'Round ' + (s.turnNo + 1) + ' / ' + s.maxTurns;
            byId('progress').innerHTML = '<i class="lit"></i>'.repeat(s.turnNo+1) + '<i></i>'.repeat(s.maxTurns-s.turnNo-1);
            if (previous) cue(523,659,784);
        }
        if (finished && previous?.phase !== 'FINISHED') finish(s);
        Board.update(s, id => send('select', id));
        drawHand(s, send);
        const count = s.handUnits.filter(u => u.area === 'QUEUED').length;
        const [phase,hint] = instructions(s,count);
        byId('phase').textContent = phase;
        byId('hint').textContent = hint;
        byId('queued').textContent = s.enableEndTurn ? count + ' / ' + (s.turnNo ? 2 : 1) + ' queued' : '';
        end.disabled = !s.enableEndTurn && !finished;
        end.innerHTML = finished ? 'Results' : s.phase === 'PROCESSING' ? 'In Battle' : !s.enableEndTurn ?
            'Waiting…' : 'End Turn <svg><use href="#arrow"/></svg>';
        end.onclick = () => finished ? result.showModal() : send('endturn');
    }

    function connect() {
        const url = new URL('/ws', location.href);
        url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
        url.search = new URLSearchParams({gameId:GAME_ID, playerId:PLAYER_ID});
        socket = new WebSocket(url);
        socket.onopen = () => {
            retries = 0;
            storage.set(saveKey, JSON.stringify({gameId:GAME_ID,playerId:PLAYER_ID}));
        };
        socket.onmessage = event => {
            const {type,data,impactMs} = JSON.parse(event.data);
            if (type === 'STATE') apply(data);
            if (type === 'BATTLE') Board.battle(data, impactMs ?? 180);
            if (type === 'OPPONENT_STATUS' && state?.phase !== 'FINISHED') {
                status(data.connected ? '' : 'Opponent disconnected');
            }
        };
        socket.onclose = () => {
            if (state?.phase === 'FINISHED') return;
            end.disabled = true;
            status('Connection lost. Reconnecting…');
            reconnect = setTimeout(async () => {
                if (retries++ >= 2) {
                    try {
                        const check = await fetch(location.href, {method:'HEAD'});
                        if (check.redirected) return location.replace('/');
                    } catch { /* Retry after a network interruption. */ }
                }
                connect();
            }, Math.min(8000, 1000 * 2 ** retries));
        };
    }

    document.addEventListener('keydown', e => {
        if (e.repeat || e.altKey || e.ctrlKey || e.metaKey || document.querySelector('dialog[open]')) return;
        if (/^[1-9]$/.test(e.key)) hand.children[Number(e.key)-1]?.click();
        if (e.key === 'Escape' && state?.selectedUnitId) send('select', state.selectedUnitId);
    });
    window.addEventListener('pagehide', () => {
        clearTimeout(reconnect);
        socket.onclose = null;
        socket.close();
    });
    window.addEventListener('pageshow', event => { if (event.persisted) connect(); });
    connect();
})();
