// One volley shares a single impact time so simultaneous hits stay together.
const Combat = (() => {
    const map = byId('map');
    const reduced = matchMedia('(prefers-reduced-motion: reduce)');
    const svgNS = 'http://www.w3.org/2000/svg';
    const clamp = (v, min, max) => Math.min(max, Math.max(min, v));
    const move = (x, y) => `translate(${x}px,${y}px)`;

    function center(piece, bounds) {
        const r = piece.getBoundingClientRect();
        return {x:r.left + r.width * .5 - bounds.left, y:r.top + r.height * .43 - bounds.top, size:r.width};
    }

    function effect(kind, point, size, frames, duration, delay = 0, text = '') {
        const el = text ? document.createElement('b') : document.createElementNS(svgNS, 'svg');
        el.classList.add('fx', kind);
        el.setAttribute('aria-hidden', 'true');
        if (text) {
            el.textContent = text;
            el.style.fontSize = size + 'px';
        } else {
            const use = document.createElementNS(svgNS, 'use');
            use.setAttribute('href', '#fx-' + kind);
            el.append(use);
            el.style.width = el.style.height = size + 'px';
        }
        el.style.left = point.x + 'px';
        el.style.top = point.y + 'px';
        map.append(el);
        const animation = el.animate(frames, {duration, delay, fill:'both'});
        animation.onfinish = animation.oncancel = () => el.remove();
        return el;
    }

    function shoot(kind, from, to, start, duration) {
        const dx = to.x - from.x, dy = to.y - from.y;
        const arrow = kind === 'arrow';
        const size = Math.max(26, from.size * (arrow ? .69 : .91));
        // Arrows arc upwards. Magic bends to the side, so opposing bolts pass
        // each other on separate paths even on the vertical phone layout.
        const distance = Math.hypot(dx,dy) || 1;
        const bend = Math.min(distance * .26, from.size * .68);
        const arcX = dy / distance * bend * (arrow ? .55 : 1);
        const arcY = arrow ? -Math.min(from.y * .5, to.y * .5, bend * Math.abs(dx) / distance) :
            -dx / distance * bend;
        const path = [];
        let previous = Math.atan2(dy,dx);
        for (let j = 0; j <= 16; j++) {
            const t = j / 16, curve = 4*t*(1-t), slope = 4-8*t;
            let angle = Math.atan2(dy + slope*arcY, dx + slope*arcX);
            // Keep a leftward shot from spinning when the tangent crosses ±π.
            if (angle - previous > Math.PI) angle -= 2*Math.PI;
            if (angle - previous < -Math.PI) angle += 2*Math.PI;
            previous = angle;
            path.push(move(t*dx + curve*arcX, t*dy + curve*arcY) + ` rotate(${angle}rad)`);
        }
        const trail = arrow ? 0 : 6;
        for (let i = trail; i >= 0; i--) {
            const frames = path.map((travel,j) => ({
                transform: travel + ` translateX(-${size * .27}px) scale(${1 - i * .12})`,
                opacity: j === 0 || j === 16 ? 0 : 1 - i * .14
            }));
            const shot = effect(kind, from, size, frames, duration, start + i * 10);
            if (from.enemy) shot.classList.add('hostile');
        }
    }

    function attack(kind, piece, a, b, impact) {
        const sprite = piece.querySelector('.sprite');
        const dx = b.x - a.x, dy = b.y - a.y;
        const distance = Math.hypot(dx,dy) || 1;
        const ux = dx/distance, uy = dy/distance;
        const side = Math.sign(dx) || (piece.classList.contains('ally') ? 1 : -1);
        const rush = kind === 'ram', close = rush || kind === 'slash';
        const reach = close ? Math.min(distance * .54, a.size * (rush ? .69 : .24)) : a.size * .08;
        const windup = a.size * (rush ? .23 : .12);
        const release = close ? .58 : .24;
        // Face the target, including enemies behind a unit on a side road.
        const facing = 'scaleX(' + side + ')';
        sprite.animate({transform:[facing, facing]}, {duration:impact + 120});
        sprite.animate([
            {translate:'0px 0px', rotate:'0deg'},
            {translate:`${-ux*windup}px ${-uy*windup - a.size*.08}px`, rotate:-side*(rush ? 4 : 12)+'deg', offset:release*.75},
            {translate:`${ux*reach}px ${uy*reach}px`, rotate:side*(rush ? 0 : 8)+'deg', offset:close ? .75 : .3},
            {translate:'0px 0px', rotate:'0deg'}
        ], {duration:impact * 4/3, easing:'linear'});
        if (!close) {
            const origin = {x:a.x + ux*a.size*.22, y:a.y + uy*a.size*.22 - a.size*.11,
                size:a.size, enemy:piece.classList.contains('enemy')};
            shoot(kind, origin, b, impact * release, impact * (1-release));
        } else if (rush) {
            burst({x:a.x - ux*windup,y:a.y + a.size*.34,size:a.size}, 'dust', impact*.5);
        } else {
            const angle = Math.atan2(dy,dx);
            const pivot = {x:a.x + dx*.33,y:a.y + dy*.33};
            effect('slash', pivot, a.size * 1.24, [
                {opacity:0,transform:`rotate(${angle-1.6}rad) scale(.5)`},
                {opacity:1,transform:`rotate(${angle-.7}rad) scale(1)`,offset:.3},
                {opacity:1,transform:`rotate(${angle}rad) scale(1.15)`,offset:.62},
                {opacity:0,transform:`rotate(${angle+1.4}rad) scale(.86)`}
            ], 250, impact - 155);
        }
    }

    function burst(point, kind, delay) {
        const dust = kind === 'dust';
        const count = dust ? 6 : 10;
        for (let i = 0; i < count; i++) {
            const angle = (i + .13) * 2 * Math.PI / count;
            const d = point.size * (.48 + (i % 3) * .17);
            const x = Math.cos(angle) * d, y = Math.sin(angle) * d;
            const particle = effect('flash', point, Math.max(8, point.size * (dust ? .31 : .21)), [
                {opacity:0, transform:'scale(.1)'},
                {opacity:1, transform:move(x*.5,y*.5),offset:.22},
                {opacity:0, transform:move(x,y+d*.3)+' scale(.35)'}
            ], 240 + (i%3)*55, delay);
            particle.classList.add(kind, 'spark');
        }
    }

    function hit(kind, target, point, a, delay) {
        const sprite = target.querySelector('.sprite');
        sprite.animate([
            {filter:'brightness(1.9) sepia(1)'},
            {filter:'brightness(1.2) sepia(1) saturate(5) hue-rotate(-38deg)'},
            {filter:'none'}
        ], {delay, duration:210});
        if (reduced.matches) return;
        const dx = point.x - a.x, dy = point.y - a.y;
        const force = point.size * (kind === 'ram' ? .26 : .13) / (Math.hypot(dx,dy) || 1);
        sprite.animate([
            {translate:'0px 0px'},
            {translate:`${dx*force}px ${dy*force}px`,offset:.24},
            {translate:'0px 0px'}
        ], {delay, duration:180});
        const flash = effect('flash', point, point.size * (kind === 'ram' ? 1.5 : 1), [
            {opacity:0, transform:'scale(.1)'},
            {opacity:1, transform:'scale(1)',offset:.23},
            {opacity:0, transform:'scale(.6) rotate(25deg)'}
        ], 210, delay - 25);
        flash.classList.add(kind + '-hit');
        burst(point, kind === 'bolt' ? 'magic' : 'ember', delay);
    }

    function damage(point, target, amount, delay, index, bounds) {
        const size = clamp(point.size * .65, 26, 52);
        const ally = target.classList.contains('ally');
        const offset = target.classList.contains('duel') ? (ally ? -1 : 1) * size*.37 : 0;
        const x = clamp(point.x + offset, size, bounds.width - size);
        const below = point.y < point.size*.5 + (index + 1.55)*size;
        const dir = below ? 1 : -1;
        const y = point.y + dir * (point.size*.53 + size*(.32 + index*.85));
        const frames = reduced.matches ? [{opacity:0},{opacity:1, offset:.01},{opacity:1}] : [
            {opacity:0, transform:'scale(.6)'},
            {opacity:1, transform:move(0,dir*size*.18)+' scale(1.25)',offset:.14},
            {opacity:1, transform:move(0,dir*size*.54),offset:.48},
            {opacity:0, transform:move(0,dir*size*1.1),offset:1}
        ];
        effect('damage', {x,y}, size, frames, 720, delay, '−' + amount)
            .classList.add(ally ? 'taken' : 'dealt');
    }

    function volley(events, pieces, delay) {
        if (document.hidden || delay <= 0) return;
        const bounds = map.getBoundingClientRect();
        const hits = new Map(), sounds = new Set();
        for (const event of events) {
            const from = pieces.get(event.attackerId), to = pieces.get(event.targetId);
            if (!from || !to) continue;
            const a = center(from,bounds), b = center(to,bounds);
            const kind = event.type === 'MELEE' ? 'slash' :
                from.dataset.unit === 'RAM' ? 'ram' : from.dataset.unit === 'ARCHER' ? 'arrow' : 'bolt';
            const index = hits.get(to) || 0;
            if (!reduced.matches) attack(kind, from, a, b, delay);
            if (!index) hit(kind, to, b, a, delay);
            damage(b,to,event.damage,delay,index,bounds);
            hits.set(to,index+1);
            sounds.add(kind);
        }
        for (const kind of sounds) combatCue(kind, delay);
    }

    function defeat(piece) {
        const point = center(piece, map.getBoundingClientRect());
        piece.style.setProperty('--hp','0%');
        piece.classList.add('fallen');
        if (!document.hidden) {
            effect('skull', point, Math.max(22, point.size*.56), reduced.matches ?
                [{opacity:1},{opacity:1}] : [
                    {opacity:0, transform:'scale(.4)'},
                    {opacity:1, transform:'scale(1.15)',offset:.24},
                    {opacity:1, transform:'scale(1)',offset:.62},
                    {opacity:0, transform:move(0,-point.size*.34)}
                ], 610);
        }
        setTimeout(() => piece.remove(), 350);
    }

    return {volley, defeat};
})();
