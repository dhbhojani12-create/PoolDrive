// Run with: node --test tests/folder-shortcuts.test.cjs
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const html = fs.readFileSync(path.join(__dirname, '..', 'index.html'), 'utf8');
const feature = html.slice(html.indexOf('/* ---------------- Private folder shortcuts ---------------- */'),
    html.indexOf('// Open a folder found by the Analysis scan:'));
const A = 'folderA123456789', B = 'folderB123456789', P = 'parent1234567890';
const FOLDER = 'application/vnd.google-apps.folder';
const account = { email: 'a@example.test', token: 'private' };
const other = { email: 'b@example.test', token: 'private2' };
const root = { id: 'root-id', mimeType: FOLDER };
const folder = (id, name, parent = root.id, extra = {}) => ({ id, name, parents: [parent], mimeType: FOLDER, ...extra });
function harness(rows = {}, overrides = {}) {
    const messages = [], historyCalls = [];
    const context = vm.createContext({
        URL, URLSearchParams, console, FOLDER, isVaultF: f => !!f.appProperties?.pooldriveVault,
        location: { href: 'https://example.test/PoolDrive/', hash: '', pathname: '/PoolDrive/', search: '' },
        history: { replaceState: (...args) => historyCalls.push(args) }, toast: (...args) => messages.push(args),
        api: async (a, endpoint) => {
            const id = endpoint.split('?')[0].slice('files/'.length);
            if (id === 'root') return root;
            const f = rows[a.email]?.[id];
            if (!f) throw new Error('Not found');
            return f;
        },
        mergedStack: async names => [{ name: 'All files', refs: null }, ...names.map(name => ({
            name, refs: name === 'Parent' ? [{ email: account.email, id: P }] : [{ email: account.email, id: A }, { email: other.email, id: B }]
        }))],
        accounts: [account, other], live: () => [account, other], isLive: () => true,
        cfg: { clientId: 'valid' }, selected: new Map(), document: { body: { dataset: {} } },
        stack: [], toFilesMode: () => {}, loadSeq: 0, loading: false,
        renderCrumbs: () => {}, renderList: () => {}, reload: async () => {},
        ...overrides
    });
    vm.runInContext(feature, context);
    const run = expr => vm.runInContext(expr, context);
    return { context, run, messages, historyCalls };
}
test('both inline scripts parse without executing', () => {
    const scripts = [...html.matchAll(/<script(?:\s[^>]*)?>([\s\S]*?)<\/script>/gi)].map(m => m[1]);
    assert.ok(scripts.length >= 2);
    scripts.forEach(script => new vm.Script(script));
});
test('IDs are validated, deduplicated and sorted; URL contains no account data', () => {
    const {run} = harness();
    assert.equal(JSON.stringify(run(`shortcutIds('${B},${A},${A}')`)), JSON.stringify([A, B]));
    assert.equal(run("shortcutIds('root,https://example.test').length"), 0);
    assert.equal(run("shortcutIds('a'.repeat(2001)).length"), 0);
    const url = run(`folderShortcutUrl(shortcutIds('${A},${B}'))`);
    assert.equal(url, `https://example.test/PoolDrive/#folder=${A},${B}`);
    assert.ok(!url.includes('private') && !url.includes('@'));
});
test('a nested pooled folder opens with refs from both accounts', async () => {
    const {run} = harness({[account.email]: {[A]: folder(A, 'Study', P), [P]: folder(P, 'Parent')}});
    const result = await run(`resolveFolderShortcut(['${A}', '${B}'], [accounts[0], accounts[1]])`);
    assert.equal(result.length, 3);
    assert.equal(result[2].name, 'Study');
    assert.equal(result[2].refs.length, 2);
});
test('a renamed/moved folder is resolved through its stable ID', async () => {
    const {run} = harness({[account.email]: {[A]: folder(A, 'Renamed')}});
    const result = await run(`resolveFolderShortcut(['${A}'], accounts)`);
    assert.equal(result[1].name, 'Renamed');
});
test('another surviving merged-folder ID can restore the shortcut', async () => {
    const {run} = harness({[other.email]: {[B]: folder(B, 'Study')}});
    const result = await run(`resolveFolderShortcut(['${A}', '${B}'], accounts)`);
    assert.equal(result[1].name, 'Study');
});
test('does not open a same-name replacement if the original ID is missing', async () => {
    const {run} = harness({[account.email]: {[A]: folder(A, 'Study')}}, {
        mergedStack: async names => [{name:'All files',refs:null}, { name:names[0], refs:[{email:account.email,id:'different-id'}] }]
    });
    assert.equal(await run(`resolveFolderShortcut(['${A}'], accounts)`), null);
});
test('vault, trashed and inaccessible ancestors cannot be opened', async () => {
    for (const extra of [{trashed:true}, {appProperties:{pooldriveVault:'1'}}]) {
        const {run} = harness({[account.email]: {[A]: folder(A, 'Study', P), [P]: folder(P, 'Hidden', root.id, extra)}});
        assert.equal(await run(`resolveFolderShortcut(['${A}'], accounts)`), null);
    }
    const {run} = harness({[account.email]: {[A]: folder(A, 'Shared', 'unknown-parent')}});
    assert.equal(await run(`resolveFolderShortcut(['${A}'], accounts)`), null);
});
test('shortcut waits for account connection and retries successfully', async () => {
    const {run, context, messages} = harness({[account.email]: {[A]: folder(A, 'Study')}}, { live: () => [] });
    context.location.hash = '#folder=' + A;
    assert.equal(run('readFolderShortcut()'), true);
    await run('openPendingFolderShortcut()');
    assert.ok(run('pendingFolderShortcut'));
    assert.match(messages[0][0], /Connect your Google accounts/);
    context.live = () => [account];
    await run('openPendingFolderShortcut()');
    assert.equal(run('stack[1].name'), 'Study');
    assert.equal(run('pendingFolderShortcut'), null);
});
test('invalid shortcut is rejected instead of opening a folder', () => {
    const {run, context, messages, historyCalls} = harness();
    context.location.hash = '#folder=bad';
    assert.equal(run('readFolderShortcut()'), false);
    assert.equal(run('pendingFolderShortcut'), null);
    assert.match(messages[0][0], /Invalid/);
    assert.equal(historyCalls.length, 1);
});

test('direct Android intent is an explicit package-targeted URI with safe fallback', () => {
    const {run} = harness();
    const url = run(`shortcutIntentUrl(['${A}'], 'Study & Audit')`);
    assert.ok(url.startsWith('intent://shortcut?ids=' + A + '&name=Study%20%26%20Audit'));
    assert.ok(url.includes('scheme=pooldrive;action=android.intent.action.VIEW;package=io.github.dhbhojani12.pooldrive;'));
    assert.ok(url.includes(encodeURIComponent('https://example.test/PoolDrive/#folder=' + A + '&shortcutHelp=1')));
});
test('Android Share payload is explicit, single-line label plus private folder URL', () => {
    const {run} = harness();
    const payload = run(`shortcutShareData(['${A}', '${B}'], 'Study\\nAudit')`);
    assert.equal(payload.title, 'Create PoolDrive shortcut');
    assert.equal(payload.text, 'PoolDrive folder shortcut\nStudy Audit\nhttps://example.test/PoolDrive/#folder=' + A + ',' + B);
    assert.equal(payload.text.split('\n').length, 3);
});
