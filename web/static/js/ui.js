const byId = id => document.getElementById(id);
const storage = {
    get(key) { try { return localStorage.getItem(key); } catch { return null; } },
    set(key, value) { try { localStorage.setItem(key, value); } catch {} },
    remove(key) { try { localStorage.removeItem(key); } catch {} }
};
const saveKey = 'yatdg_active_game';

// Short, locally synthesized cues. Start audio only in response to interaction.
let audio, muted = storage.get('yatdg_muted') === 'true';
function cue(...notes) {
    if (muted || !window.AudioContext) return;
    audio ??= new AudioContext();
    if (audio.state === 'suspended') audio.resume().catch(() => {});
    notes.forEach((hz, i) => {
        const osc = audio.createOscillator(), gain = audio.createGain();
        const t = audio.currentTime + 0.075 * i;
        osc.type = 'triangle';
        osc.frequency.value = hz;
        gain.gain.setValueAtTime(0.001, t);
        gain.gain.linearRampToValueAtTime(0.09, t + 0.012);
        gain.gain.exponentialRampToValueAtTime(0.001, t + 0.21);
        osc.connect(gain).connect(audio.destination);
        osc.start(t);
        osc.stop(t + 0.22);
    });
}
// One sound per attack kind per volley, regardless of the number of units.
function combatCue(kind, impactMs) {
    if (muted || !audio || audio.state !== 'running') return;
    const impact = audio.currentTime + impactMs / 1000;
    function sweep(start, end, duration, offset, volume) {
        const t = Math.max(audio.currentTime, impact + offset);
        const osc = audio.createOscillator(), gain = audio.createGain();
        osc.type = 'triangle';
        osc.frequency.setValueAtTime(start,t);
        osc.frequency.exponentialRampToValueAtTime(end,t + duration);
        gain.gain.setValueAtTime(.001,t);
        gain.gain.linearRampToValueAtTime(volume,t + .012);
        gain.gain.exponentialRampToValueAtTime(.001,t + duration);
        osc.connect(gain).connect(audio.destination);
        osc.start(t);
        osc.stop(t + duration);
    }
    if (kind === 'bolt') sweep(390,1360,.28,-.27,.065);
    if (kind === 'arrow') sweep(1450,320,.2,-.24,.05);
    if (kind === 'slash') {
        sweep(260,1050,.16,-.15,.06);
        sweep(1600,1300,.12,0,.035);
    }
    if (kind === 'ram') sweep(125,40,.28,0,.18);
    else sweep(220,65,.14,0,.1);
}
function soundLabel() {
    const button = byId('sound-btn');
    button.title = muted ? 'Enable sounds' : 'Mute sounds';
    button.setAttribute('aria-label', button.title);
    button.querySelector('use').setAttribute('href', muted ? '#mute' : '#sound');
}
soundLabel();
byId('sound-btn').onclick = () => {
    muted = !muted;
    storage.set('yatdg_muted', muted);
    soundLabel();
};
document.addEventListener('click', event => {
    if (event.target.closest('button:not(:disabled), .action')) cue(523, 784);
});
const fullscreen = byId('fullscreen');
fullscreen.hidden = !document.fullscreenEnabled;
fullscreen.onclick = async () => {
    try {
        if (document.fullscreenElement) await document.exitFullscreen();
        else await document.documentElement.requestFullscreen();
    } catch { fullscreen.hidden = true; }
};
document.querySelector('.help').onclick = () => byId('guide').showModal();
document.querySelectorAll('dialog').forEach(dialog => {
    dialog.querySelectorAll('.close,.dismiss').forEach(btn => btn.onclick = () => dialog.close());
    dialog.addEventListener('click', e => {
        if (e.target !== dialog) return;
        const r = dialog.getBoundingClientRect();
        if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) dialog.close();
    });
});
