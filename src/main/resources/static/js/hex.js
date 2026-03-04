/**
 * Hex math utilities for pointy-top hexagons with odd-row offset coordinates.
 * All dimensions are dynamic — call HexLayout.resize(scale) to update.
 */
const HexLayout = {
    // Base dimensions (scale=1)
    BASE_HEX_W: 40,
    BASE_HEX_H: 48,

    // Current scaled dimensions (set by resize)
    hexW: 40,
    hexH: 48,
    offsetX: 40,
    offsetY: 24,
    scale: 1,

    // Board natural size at scale=1
    NATURAL_W: 800,
    NATURAL_H: 336,

    resize(scale) {
        this.scale = scale;
        this.hexW = this.BASE_HEX_W * scale;
        this.hexH = this.BASE_HEX_H * scale;
        this.offsetX = this.hexW;
        this.offsetY = this.hexH * 0.5;
    },

    /** Compute the scale that fits the board into the given pixel box. */
    scaleToFit(availW, availH) {
        const sx = availW / this.NATURAL_W;
        const sy = availH / this.NATURAL_H;
        return Math.min(sx, sy);
    },

    /** Actual pixel size of the board at current scale. */
    boardPixelWidth() {
        // rightmost hex center + half hex width + margin
        return this.offsetX + 18 * this.hexW + this.hexW * 0.5 + 4;
    },
    boardPixelHeight() {
        return this.offsetY + 8 * (this.hexH * 0.75) + this.hexH * 0.5 + 4;
    }
};

function hexToPixel(x, y) {
    const px = HexLayout.offsetX + x * HexLayout.hexW - (y + 1) % 2 * (HexLayout.hexW / 2);
    const py = HexLayout.offsetY + y * (HexLayout.hexH * 3 / 4);
    return { px, py };
}

function pixelToHex(px, py) {
    let bestDist = Infinity;
    let bestX = 0, bestY = 0;
    for (let x = 0; x < 19; x++) {
        for (let y = 0; y < 9; y++) {
            const center = hexToPixel(x, y);
            const dx = px - center.px;
            const dy = py - center.py;
            const dist = dx * dx + dy * dy;
            if (dist < bestDist) {
                bestDist = dist;
                bestX = x;
                bestY = y;
            }
        }
    }
    const threshold = (HexLayout.hexW / 2) * (HexLayout.hexW / 2);
    if (bestDist < threshold) {
        return { x: bestX, y: bestY };
    }
    return null;
}

function drawHex(ctx, cx, cy, size) {
    const w = size;
    const h = size * 1.2;
    ctx.beginPath();
    ctx.moveTo(cx,         cy - h / 2);
    ctx.lineTo(cx + w / 2, cy - h / 4);
    ctx.lineTo(cx + w / 2, cy + h / 4);
    ctx.lineTo(cx,         cy + h / 2);
    ctx.lineTo(cx - w / 2, cy + h / 4);
    ctx.lineTo(cx - w / 2, cy - h / 4);
    ctx.closePath();
}
