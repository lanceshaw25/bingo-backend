// Watches one game's live events over WebSocket + STOMP and prints each as a line.
//
//   node scripts/watch-game.mjs <gameId> [--raw]
//
// --raw also prints every STOMP frame sent and received, to see the protocol itself.
// Set BINGO_URL to use a server other than http://localhost:8080. Needs Node 22 or newer
// (for the built-in WebSocket and fetch); no npm packages.
//
// It follows the steps in EVENTS.md, "Using sequence to stay in sync", the way a real client
// should: subscribe first and hold events, then fetch the game view, then drop events the view
// already includes. Exits when the game is over (GameWon or GameEnded).

const [gameId, ...flags] = process.argv.slice(2);
if (!gameId) {
  console.error('Usage: node scripts/watch-game.mjs <gameId> [--raw]');
  process.exit(1);
}
const raw = flags.includes('--raw');
const base = process.env.BINGO_URL ?? 'http://localhost:8080';
const wsUrl = base.replace(/^http/, 'ws') + '/ws';

// --- STOMP frames ---------------------------------------------------------------------------
// A frame is a command line, header lines, a blank line, then the body, ended by a NUL byte.

function frame(command, headers = {}, body = '') {
  const lines = Object.entries(headers).map(([k, v]) => `${k}:${v}`);
  return [command, ...lines, '', body].join('\n') + '\0';
}

function parse(text) {
  const [head, ...rest] = text.replace(/\0$/, '').split('\n\n');
  const [command, ...headerLines] = head.split('\n');
  const headers = Object.fromEntries(headerLines.map((l) => [l.slice(0, l.indexOf(':')), l.slice(l.indexOf(':') + 1)]));
  return { command, headers, body: rest.join('\n\n') };
}

const ws = new WebSocket(wsUrl);

function send(text) {
  if (raw) console.log(`>>> sent\n${text.replace(/\0/g, '^@')}`);
  ws.send(text);
}

// --- Staying in sync ------------------------------------------------------------------------

let snapshotSequence = null; // null until the game view has been fetched
let lastSequence = 0;
const held = []; // events that arrived before the game view

function handle(event) {
  if (snapshotSequence === null) {
    held.push(event); // step 1: hold events until we know where the view is
    return;
  }
  if (event.sequence <= lastSequence) {
    return; // step 3: already included in the view (or a duplicate)
  }
  if (event.sequence !== lastSequence + 1) {
    console.log(`!! gap: expected #${lastSequence + 1}, got #${event.sequence}; a real client would fetch the game view again`);
  }
  lastSequence = event.sequence;
  console.log(describe(event));
  if (event.type === 'GameWon' || event.type === 'GameEnded') {
    send(frame('DISCONNECT', { receipt: 'bye' }));
  }
}

async function fetchGameView() {
  const response = await fetch(`${base}/api/games/${gameId}`);
  if (!response.ok) {
    console.error(`Could not fetch game ${gameId}: HTTP ${response.status}`);
    process.exit(1);
  }
  const view = await response.json();
  // Step 2: the view includes every event up to its sequence.
  snapshotSequence = lastSequence = view.sequence;
  console.log(`[game view] #${view.sequence} ${view.status}, players: ${view.players.join(', ') || 'none'}, `
    + `${view.calledNumbers.length} numbers called`);
  held.splice(0).forEach(handle);
}

// --- Printing -------------------------------------------------------------------------------

function describe(e) {
  const at = `#${String(e.sequence).padStart(2)}`;
  switch (e.type) {
    case 'PlayerJoined': return `${at} ${e.name} joined`;
    case 'GameStarted': return `${at} Game started with ${e.players.join(', ')}`;
    case 'NumberCalled': return `${at} ${e.column}-${e.number}  (${e.calledCount} called)`;
    case 'ClaimRejected': return `${at} ${e.name} claimed Bingo without one! Strike ${e.strikes}, ${e.strikesLeft} left`;
    case 'PlayerDisqualified': return `${at} ${e.name} is disqualified`;
    case 'LastChance': return `${at} All numbers called. Last chance to claim until ${e.until}`;
    case 'GameWon': return `${at} ${e.winner} wins with ${e.lines.join(', ')}`
      + (e.claimed ? '' : ' (nobody claimed; they had Bingo first)');
    case 'GameEnded': return `${at} Game over: everyone was disqualified, no winner`;
    default: return `${at} ${e.type} ${JSON.stringify(e)}`;
  }
}

// --- Connection -----------------------------------------------------------------------------

ws.onopen = () => send(frame('CONNECT', { 'accept-version': '1.2', host: new URL(base).hostname }));

ws.onmessage = ({ data }) => {
  if (raw) console.log(`<<< received\n${data.replace(/\0/g, '^@')}`);
  const { command, headers, body } = parse(data);
  switch (command) {
    case 'CONNECTED':
      console.log(`[connected] ${wsUrl}, watching game ${gameId}`);
      // Ask for a receipt: the server sends RECEIPT once the subscription is in place.
      send(frame('SUBSCRIBE', { id: 'sub-0', destination: `/topic/games/${gameId}`, receipt: 'subscribed' }));
      break;
    case 'MESSAGE':
      handle(JSON.parse(body));
      break;
    case 'RECEIPT':
      if (headers['receipt-id'] === 'subscribed') {
        // Events from here on reach us, so the view can be fetched without missing any.
        // Events arriving while it is fetched are held and sorted out by sequence.
        fetchGameView();
      } else {
        ws.close(); // the receipt for DISCONNECT
      }
      break;
    case 'ERROR':
      console.error(`[error] ${headers.message}`);
      ws.close();
      break;
  }
};

ws.onerror = () => {
  console.error(`Could not connect to ${wsUrl}. Is the backend running?`);
  process.exit(1);
};
