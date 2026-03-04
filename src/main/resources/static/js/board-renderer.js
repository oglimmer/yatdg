/**
 * Board canvas renderer — draws hex fields, units, and battle animations.
 */
const BoardRenderer = {
    canvas: null,
    ctx: null,
    fields: [],
    units: [],
    battleEvents: [],

    init() {
        this.canvas = document.getElementById('boardCanvas');
        this.ctx = this.canvas.getContext('2d');
    },

    resizeCanvas() {
        this.canvas.width = Math.ceil(HexLayout.boardPixelWidth());
        this.canvas.height = Math.ceil(HexLayout.boardPixelHeight());
    },

    setFields(fields) {
        this.fields = fields;
    },

    setUnits(units) {
        this.units = units;
    },

    render() {
        const ctx = this.ctx;
        const hw = HexLayout.hexW;
        ctx.clearRect(0, 0, this.canvas.width, this.canvas.height);

        // Draw fields
        for (const f of this.fields) {
            const { px, py } = hexToPixel(f.x, f.y);
            drawHex(ctx, px, py, hw - 2);
            ctx.fillStyle = f.color;
            ctx.fill();
            ctx.strokeStyle = f.selectable ? '#FFFFFF' : '#555555';
            ctx.lineWidth = f.selectable ? 2 : 1;
            ctx.stroke();

            if (f.selectable) {
                drawHex(ctx, px, py, hw - 6);
                ctx.strokeStyle = '#FFD700';
                ctx.lineWidth = 1;
                ctx.stroke();
            }
        }

        // Draw units on board (queued units drawn as ghosts)
        for (const u of this.units) {
            if (u.area !== 'BOARD' && u.area !== 'QUEUED') continue;
            const { px, py } = hexToPixel(u.x, u.y);
            if (u.area === 'QUEUED') {
                ctx.globalAlpha = 0.4;
            }
            this.drawUnit(ctx, px, py, u);
            ctx.globalAlpha = 1.0;
        }

        // Draw battle animations
        if (this.battleEvents.length > 0) {
            this.drawBattles(ctx);
        }
    },

    drawUnit(ctx, cx, cy, unit) {
        const hw = HexLayout.hexW;
        const s = HexLayout.scale;

        ctx.beginPath();
        ctx.arc(cx, cy, hw * 0.3, 0, Math.PI * 2);
        ctx.fillStyle = unit.color;
        ctx.fill();
        ctx.strokeStyle = '#000';
        ctx.lineWidth = 1.5;
        ctx.stroke();

        ctx.fillStyle = '#000';
        ctx.font = 'bold ' + Math.round(12 * s) + 'px monospace';
        ctx.textAlign = 'center';
        ctx.textBaseline = 'middle';
        ctx.fillText(unit.name.charAt(0), cx, cy - 2 * s);

        const barW = hw * 0.5;
        const barH = Math.max(2, 3 * s);
        const barX = cx - barW / 2;
        const barY = cy + 10 * s;
        const hpRatio = unit.hp / unit.maxHp;
        ctx.fillStyle = '#333';
        ctx.fillRect(barX, barY, barW, barH);
        ctx.fillStyle = hpRatio > 0.5 ? '#2ecc71' : hpRatio > 0.25 ? '#f39c12' : '#e74c3c';
        ctx.fillRect(barX, barY, barW * hpRatio, barH);
    },

    showBattles(events) {
        this.battleEvents = events;
        this.render();
        setTimeout(() => {
            this.battleEvents = [];
            this.render();
        }, 1200);
    },

    drawBattles(ctx) {
        const s = HexLayout.scale;
        for (const evt of this.battleEvents) {
            const attacker = this.units.find(u => u.id === evt.attackerId);
            const target = this.units.find(u => u.id === evt.targetId);
            if (!attacker || !target) continue;

            const from = hexToPixel(attacker.x, attacker.y);
            const to = hexToPixel(target.x, target.y);

            ctx.beginPath();
            ctx.moveTo(from.px, from.py);
            ctx.lineTo(to.px, to.py);
            ctx.strokeStyle = evt.type === 'RANGED' ? '#e74c3c' : '#f1c40f';
            ctx.lineWidth = 2;
            ctx.setLineDash([4, 4]);
            ctx.stroke();
            ctx.setLineDash([]);

            const midX = (from.px + to.px) / 2;
            const midY = (from.py + to.py) / 2;
            ctx.fillStyle = '#e74c3c';
            ctx.font = 'bold ' + Math.round(14 * s) + 'px monospace';
            ctx.textAlign = 'center';
            ctx.fillText('-' + evt.damage, midX, midY - 8 * s);
        }
    },

    getFieldAt(px, py) {
        const coord = pixelToHex(px, py);
        if (!coord) return null;
        return this.fields.find(f => f.x === coord.x && f.y === coord.y) || null;
    }
};
