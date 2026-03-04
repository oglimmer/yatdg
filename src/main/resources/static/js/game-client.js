/**
 * STOMP client — connects to server, handles messages, dispatches clicks.
 */
(function () {
    let stompClient = null;
    let connected = false;

    const SIDE_PANEL_BASE_W = 130; // base width of side panel at scale=1
    const GAP = 15;

    function computeAndApplyScale() {
        const vw = window.innerWidth - 40;   // body padding
        const vh = window.innerHeight - 40;

        // Board takes most width; side panel takes SIDE_PANEL_BASE_W * scale + GAP
        // We solve: boardW + GAP + sideW = vw, boardH = vh
        // boardW / NATURAL_W = boardH / NATURAL_H = scale
        // sideW = SIDE_PANEL_BASE_W * scale
        // So: NATURAL_W * scale + GAP + SIDE_PANEL_BASE_W * scale = vw
        //     scale = (vw - GAP) / (NATURAL_W + SIDE_PANEL_BASE_W)
        const scaleW = (vw - GAP) / (HexLayout.NATURAL_W + SIDE_PANEL_BASE_W);
        const scaleH = vh / HexLayout.NATURAL_H;
        const scale = Math.min(scaleW, scaleH);

        HexLayout.resize(scale);
        BoardRenderer.resizeCanvas();
        HandRenderer.resizeCanvas(BoardRenderer.canvas.height);

        // Resize info panel to match
        const infoPanel = document.getElementById('info-panel');
        infoPanel.style.width = Math.ceil(120 * scale) + 'px';
        infoPanel.style.fontSize = Math.max(0.7, 0.85 * scale) + 'rem';
    }

    function init() {
        BoardRenderer.init();
        HandRenderer.init();
        computeAndApplyScale();
        connectWebSocket();
        bindEvents();

        window.addEventListener('resize', function () {
            computeAndApplyScale();
            BoardRenderer.render();
            HandRenderer.render();
        });
    }

    function connectWebSocket() {
        const socket = new SockJS('/ws');
        stompClient = Stomp.over(socket);
        stompClient.debug = null;

        stompClient.connect({}, function () {
            connected = true;

            stompClient.subscribe(
                '/topic/game/' + GAME_ID + '/player/' + PLAYER_ID,
                function (msg) {
                    const envelope = JSON.parse(msg.body);
                    handleMessage(envelope);
                }
            );

            stompClient.send('/app/game/' + GAME_ID + '/connect', {},
                JSON.stringify({ playerId: PLAYER_ID, uiElementId: '' }));

            // Save game info for rejoin from lobby
            try {
                localStorage.setItem('yatdg_active_game', JSON.stringify({
                    gameId: GAME_ID,
                    playerId: PLAYER_ID,
                    url: window.location.href
                }));
            } catch (e) { /* ignore */ }
        });
    }

    function handleMessage(envelope) {
        switch (envelope.type) {
            case 'STATE':
                applyState(envelope.data);
                break;
            case 'BATTLE':
                BoardRenderer.showBattles(envelope.data);
                break;
            case 'HELP':
                document.getElementById('help-text').textContent = envelope.data;
                break;
            case 'OPPONENT_STATUS':
                showOpponentStatus(envelope.data.connected);
                break;
        }
    }

    let opponentStatusTimeout = null;

    function showOpponentStatus(isConnected) {
        const el = document.getElementById('opponent-status');
        if (opponentStatusTimeout) {
            clearTimeout(opponentStatusTimeout);
            opponentStatusTimeout = null;
        }
        if (isConnected) {
            el.textContent = 'Opponent reconnected';
            el.className = 'reconnected';
            el.style.display = 'block';
            opponentStatusTimeout = setTimeout(function () {
                el.style.display = 'none';
            }, 5000);
        } else {
            el.textContent = 'Opponent disconnected';
            el.className = 'disconnected';
            el.style.display = 'block';
        }
    }

    let lastHandUnits = [];

    function applyState(state) {
        BoardRenderer.setFields(state.fields);
        BoardRenderer.setUnits(state.units);
        BoardRenderer.render();

        lastHandUnits = state.handUnits;
        HandRenderer.setUnits(state.handUnits);
        HandRenderer.selectedUnitId = state.selectedUnitId || null;
        HandRenderer.render();

        document.getElementById('help-text').textContent = state.helpText;
        const round = state.turnNo + 1;
        document.getElementById('turn-info').textContent = 'Round ' + round + ' / ' + state.maxTurns;

        document.getElementById('my-score').textContent = state.myScore;
        document.getElementById('opp-score').textContent = state.opponentScore;

        const btn = document.getElementById('endTurnBtn');
        btn.style.display = state.enableEndTurn ? 'block' : 'none';
        btn.disabled = !state.enableEndTurn;

        // Clear rejoin data when game is finished
        if (state.phase === 'FINISHED') {
            try { localStorage.removeItem('yatdg_active_game'); } catch (e) { /* ignore */ }
        }

        updateUnitInfo(state.selectedUnitId);
    }

    function showScoringHelp() {
        document.getElementById('unit-info').style.display = 'none';
        document.getElementById('scoring-help').style.display = 'block';
    }

    function hideScoringHelp() {
        document.getElementById('scoring-help').style.display = 'none';
    }

    function updateUnitInfo(selectedId) {
        const el = document.getElementById('unit-info');
        if (!selectedId) {
            el.style.display = 'none';
            return;
        }
        const unit = lastHandUnits.find(u => u.id === selectedId);
        if (!unit) {
            el.style.display = 'none';
            return;
        }
        const rangeText = unit.range < 0 ? 'Unlimited' : unit.range === 0 ? '-' : unit.range + ' hex';
        const rangedText = unit.rangedAtk > 0 ? unit.rangedAtk : '-';
        const meleeText = unit.meleeAtk > 0 ? unit.meleeAtk : '-';

        hideScoringHelp();
        el.innerHTML =
            '<div class="unit-name">' + unit.name + '</div>' +
            '<div class="stat-row"><span class="stat-label">HP</span><span class="stat-value">' + unit.hp + ' / ' + unit.maxHp + '</span></div>' +
            '<div class="stat-row"><span class="stat-label">Melee Atk</span><span class="stat-value">' + meleeText + '</span></div>' +
            '<div class="stat-row"><span class="stat-label">Ranged Atk</span><span class="stat-value">' + rangedText + '</span></div>' +
            '<div class="stat-row"><span class="stat-label">Range</span><span class="stat-value">' + rangeText + '</span></div>' +
            '<div class="deploy-note">' + unit.deployRestriction + '</div>';
        el.style.display = 'block';
    }

    function sendSelect(uiElementId) {
        if (!connected) return;
        stompClient.send('/app/game/' + GAME_ID + '/select', {},
            JSON.stringify({ playerId: PLAYER_ID, uiElementId: uiElementId }));
    }

    function sendEndTurn() {
        if (!connected) return;
        stompClient.send('/app/game/' + GAME_ID + '/endturn', {},
            JSON.stringify({ playerId: PLAYER_ID }));
    }

    function canvasClickCoords(e) {
        const rect = e.target.getBoundingClientRect();
        // Account for CSS vs canvas resolution scaling
        const scaleX = e.target.width / rect.width;
        const scaleY = e.target.height / rect.height;
        return {
            x: (e.clientX - rect.left) * scaleX,
            y: (e.clientY - rect.top) * scaleY
        };
    }

    function bindEvents() {
        // Hand unit clicks via callback
        HandRenderer.onUnitClick = function (unit) {
            if (HandRenderer.selectedUnitId === unit.id) {
                sendSelect(unit.id);
                HandRenderer.selectedUnitId = null;
            } else {
                sendSelect(unit.id);
                HandRenderer.selectedUnitId = unit.id;
            }
            HandRenderer.render();
            updateUnitInfo(HandRenderer.selectedUnitId);
        };

        document.getElementById('boardCanvas').addEventListener('click', function (e) {
            const { x, y } = canvasClickCoords(e);
            const field = BoardRenderer.getFieldAt(x, y);
            if (field && field.selectable) {
                sendSelect('field_' + field.x + '_' + field.y);
            }
        });

        document.getElementById('endTurnBtn').addEventListener('click', function () {
            sendEndTurn();
        });

        document.getElementById('helpBtn').addEventListener('click', function () {
            const sh = document.getElementById('scoring-help');
            if (sh.style.display === 'none') {
                showScoringHelp();
            } else {
                hideScoringHelp();
            }
        });
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();
