const multiplayer = byId('multiplayer');
const list = byId('game-list');
const invite = new URLSearchParams(location.search).get('join');
let savedID, timer;
async function restore() {
    const solo = document.querySelector('.menu form button');
    solo.classList.add('gold');
    byId('resume').hidden = true;
    savedID = null;
    try {
        const save = JSON.parse(storage.get(saveKey));
        if (!save || ![save.gameId, save.playerId].every(id => /^[a-f0-9]{16}$/.test(id))) return;
        savedID = save.gameId;
        const path = '/games/' + savedID + '/play?playerId=' + save.playerId;
        const response = await fetch(path, {method: 'HEAD', cache: 'no-store'});
        if (response.headers.get('X-Game-Active')) {
            byId('resume').href = path;
            solo.classList.remove('gold');
            byId('resume').hidden = false;
        }
    } catch { /* The menu also works without local storage. */ }
}
async function refreshGames() {
    try {
        const response = await fetch('/api/games', {cache: 'no-store'});
        const games = await response.json();
        const rows = games.filter(g => g.id !== savedID || invite === g.id)
            .sort((a,b) => Number(b.id === invite) - Number(a.id === invite));
        const markup = rows.map(({id}) => `
            <form class="game-item" method="post" action="/games/${id}/join">
                <span>${invite === id ? 'Invitation' : 'Game'} #${id.slice(0,8)}</span>
                <button class="action">Join</button>
            </form>`).join('');
        const message = invite && !rows.some(g => g.id === invite)
            ? '<p>This invitation has expired or the game is full.</p>' : '';
        const html = message + (markup || '<p>No games open. Create one to invite a friend.</p>');
        if (list.innerHTML !== html) list.innerHTML = html;
    } catch {
        list.textContent = 'Could not load open games. Retrying…';
    }
}
function openGames() {
    multiplayer.showModal();
    refreshGames();
    clearInterval(timer);
    timer = setInterval(refreshGames, 3000);
}
byId('online').onclick = openGames;
multiplayer.onclose = () => clearInterval(timer);
list.onsubmit = async event => {
    event.preventDefault();
    const form = event.target;
    form.querySelector('button').disabled = true;
    try {
        const response = await fetch(form.action, {method:'POST'});
        if (response.ok && response.redirected) return location.assign(response.url);
        list.textContent = 'This game is no longer available.';
    } catch { list.textContent = 'Could not join. Retrying the list…'; }
};
window.addEventListener('pageshow', () => {
    restore();
    if (invite && !multiplayer.open) openGames();
});
const scenery = document.querySelector('.scenery');
for (let i = 0; i < 32; i++) {
    const spark = document.createElement('i');
    spark.style.cssText = `left:${Math.random()*100}%;top:${55+Math.random()*46}%;animation-delay:-${Math.random()*10}s;animation-duration:${5+Math.random()*7}s`;
    scenery.append(spark);
}
