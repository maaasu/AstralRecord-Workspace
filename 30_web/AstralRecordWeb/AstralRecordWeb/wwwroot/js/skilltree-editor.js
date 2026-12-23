import { parseSkillTreeJson } from './skilltree-scope.mjs';
import { initializeViewer } from './skilltree-viewer.js';
import { createDraft, draftContext, settleDraft, directNodeChanges } from './skilltree-draft.mjs';
import { loadPreferences, savePreferences, createTreeSound } from './skilltree-preferences.mjs';

const editor = document.querySelector('[data-skilltree-editor]');
if (editor?.querySelector('[data-editor-state]')) {
    const viewer = editor.querySelector('[data-skilltree-viewer]');
    if (viewer && !viewer.getViewState) initializeViewer(viewer);
    startEditor(editor);
}

function startEditor(editor) {
    let state = parseSkillTreeJson(editor.querySelector('[data-editor-state]').textContent);
    let viewer = editor.querySelector('[data-skilltree-viewer]');
    if (!viewer) return;
    let selectedId = viewer.getViewState?.().selectedId, sourceClassId = '', selectedStatus = '';
    let submitting = false, refreshing, polling, lastRead = Date.now(), needsReview = false;
    let submissionCount = 0, operationReadError = '';
    let changes = [], draft = createDraft(state), baseline = draftContext(state), confirmation = null, draftOperationId = null;
    let operation = state.pendingOperation ?? null, unknownSubmission = null;
    const revision = editor.dataset.gameRevision || '';
    const storageKey = `skilltree-operation:${editor.dataset.accountId}` + (revision ? ':' + revision : '');
    const terminal = new Set(['APPLIED', 'RECONFIRMATION_REQUIRED', 'FAILED', 'CANCELED', 'EXPIRED']);
    const labels = { PENDING_ONLINE: '適用待ち', PENDING_OFFLINE: '適用待ち（次回参加時に検証）', CLAIMED: '適用待ち（サーバーで確認中）', APPLIED: '反映しました', RECONFIRMATION_REQUIRED: '再確認が必要', FAILED: '失敗', CANCELED: '取消済み', EXPIRED: '期限切れ・再確認が必要' };
    const q = selector => editor.querySelector(selector);
    const text = (selector, value) => { const el = q(selector), next = value ?? ''; if (el && el.textContent !== next) el.textContent = next; };
    const preferences = loadPreferences(), sound = createTreeSound(preferences);
    let audibleOperationId = null, lastCpView = '', draftInputKey = '';
    const soundedResults = new Set();
    const renderPreferences = () => {
        q('[data-editor-directional-click]').checked = preferences.directionalClick;
        text('[data-editor-pointer-actions]', preferences.directionalClick ? '左クリックで解放、右クリックで解除。' : '左クリックで選択、右クリックで操作を選択。');
        q('[data-editor-sound]').checked = preferences.sound;
        q('[data-editor-volume]').value = String(preferences.volume);
        text('[data-editor-volume-label]', `${preferences.volume}%`);
    };
    renderPreferences();
    editor.addEventListener('pointerdown', () => sound.arm(), { capture: true });
    editor.addEventListener('keydown', () => sound.arm(), { capture: true });
    editor.addEventListener('change', event => {
        if (event.target.matches('[data-editor-directional-click]')) {
            preferences.directionalClick = event.target.checked;
            savePreferences(preferences);
            renderPreferences();
            return;
        }
        if (!event.target.matches('[data-editor-sound]')) return;
        preferences.sound = event.target.checked;
        savePreferences(preferences); sound.update(); sound.arm();
        sound.play('accepted');
    });
    editor.addEventListener('input', event => {
        if (!event.target.matches('[data-editor-volume]')) return;
        preferences.volume = Number(event.target.value);
        savePreferences(preferences); sound.update(); sound.arm(); renderPreferences();
    });
    const number = value => Number.isFinite(value) ? value.toLocaleString('ja-JP') : '—';
    const delta = (before, after) => Number.isFinite(before) && Number.isFinite(after) && after !== before ? `（${after > before ? '+' : ''}${number(after - before)}）` : '';
    const editorUrl = new URL(editor.dataset.editorEndpoint || location.href, location.href);
    const lifecycle = new AbortController();
    const page = editor.closest('[data-player-hub-content]');
    const endpoint = (handler, extra = {}) => {
        const url = new URL(editorUrl);
        url.hash = '';
        url.search = new URLSearchParams({ handler, ...extra }); return url;
    };
    const request = async (handler, method = 'GET', body, extra, deadline = lifecycle.signal) => {
        const signal = AbortSignal.any([lifecycle.signal, deadline, AbortSignal.timeout(10000)]);
        const response = await fetch(endpoint(handler, extra), {
            method, cache: 'no-store', credentials: 'same-origin',
            signal,
            headers: { 'Content-Type': 'application/json', 'X-Game-Revision': revision, RequestVerificationToken: q('input[name="__RequestVerificationToken"]').value },
            body: body === undefined ? undefined : JSON.stringify(body),
        });
        if (response.headers.get('X-Game-Reference-Changed')) {
            text('[data-game-target]', '参照先が変更されました。マイページから開き直してください。');
        }
        if (!response.ok || response.redirected) throw new Error(String(response.status));
        return handler === 'State' ? parseSkillTreeJson(await response.text()) : response.json();
    };
    const remember = payload => { try { sessionStorage.setItem(storageKey, JSON.stringify(payload)); } catch { /* The operation id is still held in memory. */ } };
    const forget = () => { try { sessionStorage.removeItem(storageKey); } catch { /* Storage may be disabled. */ } };
    const reason = () => {
        if (Date.now() - lastRead > 15000) return '最新の状態を再取得してください。';
        if (state.requiresViewConfirmation && state.reason) return state.reason;
        if (state.connection?.status === 'unknown' || state.connection?.status === 'stale') return '接続状態を確認できません。マイページで接続情報を確認してください。';
        if (state.connection?.status === 'online' && !state.connection.canEdit) return state.reason || 'ログイン中の編集は、拠点またはスキルツリーワールドで行ってください。';
        if (!state.canEdit) return state.reason || 'サーバーの更新待ち、または状態の再確認が必要です。';
        if (!state.supportsBatch) return state.reason || '一括編集に対応するサーバーの更新を待っています。';
        return '';
    };
    const busy = () => Boolean(submitting || unknownSubmission || operation && !terminal.has(operation.status));
    const invalidateConfirmation = () => {
        confirmation = null;
        q('[data-editor-confirm]').close();
    };
    editor.addEventListener('cancel', event => {
        if (!event.target.matches('[data-editor-confirm]')) return;
        event.preventDefault();
        invalidateConfirmation();
    }, { capture: true });
    const syncTree = () => {
        if (!draft.tree?.nodes?.length) return;
        const sanctum = viewer.closest('.ar-tree-sanctum');
        const currentClass = String(state.currentClassId ?? sanctum.dataset.treeDefaultClass).trim().toLowerCase();
        const classChanged = currentClass !== sanctum.dataset.treeDefaultClass;
        if (classChanged) {
            sanctum.dataset.treeDefaultClass = currentClass;
            sanctum.dataset.treeDefaultClassName = state.points?.classes?.find(entry => entry.classId.toLowerCase() === currentClass)?.className ?? '';
        }
        if (!classChanged && viewer.updateTree?.(draft.tree)) return;
        const viewState = viewer.getViewState?.();
        if (classChanged && viewState) { viewState.scopeClass = currentClass; viewState.recenter = true; }
        q('[data-editor-node-actions]').close();
        const replacement = viewer.cloneNode(true);
        replacement.querySelector('[data-tree-stars]')?.replaceChildren();
        replacement.querySelector('[data-tree-json]').textContent = JSON.stringify(draft.tree);
        viewer.dispose?.(); viewer.replaceWith(replacement); viewer = replacement;
        initializeViewer(viewer, viewState);
        renderPreferences();
    };
    const rebuildDraft = () => {
        // The generation is part of the key so a definition-only change still refreshes browse-only classes.
        const key = JSON.stringify([state.generationId, state.currentClassId, state.tree, state.points, state.relockGoldCost, changes]);
        if (key === draftInputKey) return;
        draftInputKey = key; draft = createDraft(state, changes); syncTree();
    };
    const hasBalance = () => Date.now() - lastRead <= 15000 && state.balanceKind !== 'UNKNOWN';
    const renderNodeBalance = node => {
        const output = q('[data-editor-node-balance]');
        output.hidden = node.pointType === 'CP' && node.pointCost === 0;
        if (output.hidden) return;
        if (!hasBalance()) { output.textContent = '所持ポイントを確認できません'; return; }
        const savedNode = node.draftAction === 'RELOCK' ? state.tree.nodes.find(item => item.nodeId === node.nodeId) : node;
        const sourceId = (savedNode?.consumedClassId || node.cpSourceClassId || sourceClassId).toLowerCase();
        const cp = state.points?.classes?.find(item => item.classId.toLowerCase() === sourceId);
        const plannedCp = draft.points.classes.find(item => item.classId === cp?.classId);
        if (node.pointType === 'CP' && !cp) {
            output.textContent = node.requiresCpSourceSelection && !sourceId ? '消費元クラスを選ぶとCP残高を表示します' : '対象クラスのCPを確認できません';
            return;
        }
        const balance = cp ? cp.availableCp : state.points?.pp;
        const planned = cp ? plannedCp?.availableCp : draft.points.pp;
        const unit = cp ? 'CP' : 'PP';
        const title = cp ? `${cp.className}の所持${unit}` : '所持PP';
        output.textContent = `${title} ${number(balance)}` + (changes.length && balance !== planned ? ` → 変更後 ${number(planned)}` : '');
    };
    const renderSelection = () => {
        const node = draft.tree.nodes.find(n => n.nodeId === selectedId);
        const source = q('[data-editor-source]');
        const status = q('[data-editor-status-choice]');
        const contextAction = q('[data-editor-node-action]');
        const mapAction = q('[data-editor-map-action]');
        if (!node) {
            const unavailable = (viewer.isReadOnlyNode?.(selectedId) ? 'このクラスのノードは閲覧のみです。就職中のクラスで解放できます。' : '')
                || reason() || 'ノードの状態を確認できません。';
            q('[data-editor-node-balance]').hidden = Boolean(viewer.isReadOnlyNode?.(selectedId));
            text('[data-editor-node-balance]', '所持ポイントを確認できません');
            q('[data-editor-source-label]').hidden = true;
            source.disabled = true;
            q('[data-editor-status-label]').hidden = true;
            status.disabled = true;
            text('[data-editor-consumed]', '');
            text('[data-editor-preview]', '');
            text('[data-editor-operation-reason]', unavailable);
            q('[data-editor-submit]').disabled = true;
            text('[data-editor-submit]', '変更案へ追加');
            text('[data-editor-node-actions-title]', q('[data-node-name]').textContent);
            text('[data-editor-node-actions-reason]', unavailable);
            text('[data-editor-node-action]', '変更案へ追加');
            contextAction.disabled = true;
            mapAction.disabled = true;
            mapAction.title = unavailable;
            mapAction.removeAttribute('aria-label');
            text('[data-editor-map-action]', '操作不可');
            return;
        }
        const staged = changes.some(change => change.nodeId === node.nodeId);
        const fresh = hasBalance();
        q('[data-editor-source-label]').hidden = !fresh || !node.requiresCpSourceSelection || node.isUnlocked || staged;
        const sourceKey = JSON.stringify([node.nodeId, node.isUnlocked, node.pointCost, node.cpSources]);
        if (source.dataset.optionsKey !== sourceKey) {
        source.dataset.optionsKey = sourceKey;
        source.replaceChildren();
        if (node.requiresCpSourceSelection && !node.isUnlocked) {
            const empty = document.createElement('option'); empty.value = ''; empty.textContent = '消費元クラスを選択'; source.append(empty);
            for (const item of node.cpSources ?? []) {
                const option = document.createElement('option'); option.value = item.classId;
                option.textContent = `${item.className}（変更後 ${number(Math.max(0, item.availableCp))} CP）`;
                option.disabled = item.availableCp < node.pointCost; source.append(option);
            }
        }
        source.value = sourceClassId;
        }
        source.disabled = !fresh || busy();
        const statusOptions = node.statusChoice?.options ?? [];
        q('[data-editor-status-label]').hidden = !fresh || !statusOptions.length || node.isUnlocked || staged;
        const statusKey = JSON.stringify([node.nodeId, statusOptions]);
        if (status.dataset.optionsKey !== statusKey) {
            status.dataset.optionsKey = statusKey;
            status.replaceChildren(new Option('能力値を選択', ''),
                ...statusOptions.map(option => new Option(option.label, option.status)));
        }
        status.value = selectedStatus;
        status.disabled = !fresh || busy();
        renderNodeBalance(node);
        const change = { action: node.isUnlocked ? 'RELOCK' : 'UNLOCK', nodeId: node.nodeId, sourceClassId: node.requiresCpSourceSelection ? sourceClassId || null : null, selectedStatus: node.isUnlocked ? null : selectedStatus || null };
        const error = staged ? '' : draft.check(change);
        text('[data-editor-consumed]', node.isUnlocked && node.pointType === 'CP' ? node.pointCost === 0 ? '消費なし（0 CP）' : `消費元：${node.consumedClassName || '確認が必要'}` : '');
        text('[data-editor-preview]', staged ? 'このノードは変更案に入っています。まだ適用されていません。' : node.isUnlocked
            ? `返還：${node.pointType === 'CP' ? (node.consumedClassName || '消費元クラス') + ' CP' : 'PP'} ${number(node.pointCost)} ／ 解除費用 ${number(state.relockGoldCost)} Gold`
            : `解放費用：${node.pointType === 'CP' ? (node.requiresCpSourceSelection ? '選択クラスのCP' : (node.cpSourceClassName || '対象クラス') + ' CP') : 'PP'} ${number(node.pointCost)}`);
        text('[data-editor-operation-reason]', error);
        const actionLabel = staged ? 'この変更を案から外す' : node.isUnlocked ? '解除を変更案へ追加' : '解放を変更案へ追加';
        const blocked = reason() || (busy() ? '適用結果の確認が終わるまでお待ちください。' : '')
            || (!staged && (draft.error || (needsReview ? '変更案を最新の状態で再確認してください。' : '')));
        text('[data-editor-submit]', actionLabel);
        q('[data-editor-submit]').disabled = Boolean(blocked || error);
        const chooseSource = !blocked && !staged && !node.isUnlocked && node.requiresCpSourceSelection
            && node.pointCost > 0 && !sourceClassId && node.canUnlock;
        const chooseStatus = !blocked && !staged && !node.isUnlocked && statusOptions.length
            && !selectedStatus && node.canUnlock;
        contextAction.dataset.choice = chooseSource ? 'source' : chooseStatus ? 'status-choice' : '';
        contextAction.disabled = Boolean(blocked || error && !chooseSource && !chooseStatus);
        text('[data-editor-node-actions-title]', node.name);
        const actionReason = blocked || error || q('[data-editor-preview]').textContent;
        text('[data-editor-node-actions-reason]', actionReason);
        text('[data-editor-node-action]', chooseSource ? '消費元クラスを選ぶ' : chooseStatus ? '能力値を選ぶ' : actionLabel);
        const mapLabel = staged ? '変更案から外す' : node.isUnlocked ? '解除' : '解放';
        mapAction.disabled = contextAction.disabled;
        mapAction.title = actionReason;
        mapAction.setAttribute('aria-label', `${node.name}を${mapLabel}`);
        text('[data-editor-map-action]', mapLabel);
    };
    const render = () => {
        // The viewer reads other classes from the same definition generation the editor shows.
        if (editor.dataset.treeGeneration !== (state.generationId ?? '')) editor.dataset.treeGeneration = state.generationId ?? '';
        const fresh = hasBalance();
        const before = fresh ? state.points ?? {} : {}, after = fresh ? draft.points : {};
        viewer.setClassPoints?.(before.classes);
        text('[data-editor-heading-account]', state.accountName);
        text('[data-editor-balance-kind]', !fresh ? '残高未確認' : state.balanceKind === 'SAVED' ? (state.connection?.status === 'online' ? '保存済み残高' : 'オフライン・保存済み残高') : '確定残高');
        text('[data-editor-pp]', number(before.pp));
        text('[data-editor-pp-after]', fresh && changes.length ? '→ ' + number(after.pp) : '');
        const currentClassId = state.currentClassId?.toLowerCase();
        const current = before.classes?.find(item => item.classId.toLowerCase() === currentClassId);
        const plannedCurrent = after.classes?.find(item => item.classId === current?.classId);
        text('[data-editor-current-class]', current ? current.className + 'CP' : 'クラスCP');
        text('[data-editor-current-cp]', number(current?.availableCp));
        text('[data-editor-current-cp-after]', current && changes.length ? '→ ' + number(plannedCurrent?.availableCp) : '');
        text('[data-editor-gold]', number(before.gold));
        text('[data-editor-gold-after]', draft.goldCost ? `必要 ${number(draft.goldCost)} Gold ／ 変更後 ${number(after.gold)}` : '解除費用なし');
        const cpView = JSON.stringify([before.classes, after.classes, changes.length > 0]);
        if (cpView !== lastCpView) {
        lastCpView = cpView;
        const cp = q('[data-editor-cp]'); cp.replaceChildren();
        for (const item of before.classes ?? []) {
            const planned = after.classes?.find(c => c.classId === item.classId)?.availableCp;
            const badge = document.createElement('span'), label = document.createElement('span'), value = document.createElement('strong'), preview = document.createElement('small');
            label.textContent = item.className; value.textContent = number(item.availableCp);
            preview.textContent = changes.length ? `変更後 ${number(planned)} CP ${delta(item.availableCp, planned)}` : '';
            badge.append(label, value, preview); cp.append(badge);
        }
        if (!cp.childElementCount) cp.textContent = '残高を確認できません';
        }
        text('[data-editor-status]', operationReadError || (unknownSubmission ? '適用結果を確認中' : needsReview ? operation?.status === 'CANCELED' ? '取消済み・変更案を再確認' : '再確認が必要' : operation ? (labels[operation.status] ?? '再確認が必要') + (operation.changes?.length ? `（${operation.changes.length}件）` : '') : '編集中'));
        text('[data-editor-draft-count]', changes.length ? `変更案 ${changes.length} 件` : '変更なし');
        text('[data-editor-reason]', reason() || draft.error || (operation && terminal.has(operation.status) ? operation.reason : '') || (needsReview ? operation?.status === 'CANCELED' ? '要求を取り消しました。未適用の変更案を再確認すると、編集を続けられます。' : '最新の残高・条件・状態で変更案を再確認してください。' : ''));
        q('[data-editor-cancel]').hidden = !operation || terminal.has(operation.status);
        q('[data-editor-cancel]').disabled = submitting;
        q('[data-editor-undo]').disabled = busy() || !changes.length;
        q('[data-editor-clear]').disabled = busy() || !changes.length;
        q('[data-editor-review]').hidden = !needsReview;
        q('[data-editor-review]').disabled = busy() || Boolean(reason() || draft.error);
        q('[data-editor-batch-review]').disabled = busy() || !changes.length || needsReview || Boolean(reason() || draft.error);
        renderSelection();
    };
    const refreshState = async (refreshClassIndex, deadline) => {
        try {
            const next = await request('State', 'GET', undefined, undefined, deadline);
            if (lifecycle.signal.aborted || !submitting && viewer.isInteracting?.()) return false;
            const nextContext = draftContext(next);
            if (changes.length && nextContext !== baseline) { needsReview = true; invalidateConfirmation(); }
            state = next; lastRead = Date.now();
            // Other-class browsing must follow a new definition generation before the map is rebuilt.
            editor.dataset.treeGeneration = state.generationId ?? '';
            if (!changes.length) baseline = nextContext;
            if (next.pendingOperation && !(operation?.operationId === next.pendingOperation.operationId && terminal.has(operation.status)))
                operation = next.pendingOperation;
            rebuildDraft(); render();
            viewer.refreshClasses?.(refreshClassIndex);
            return true;
        } catch {
            if (!lifecycle.signal.aborted) { lastRead = 0; invalidateConfirmation(); render(); }
            return false;
        }
    };
    const refresh = (refreshClassIndex = false, deadline) => {
        refreshing ??= refreshState(refreshClassIndex, deadline).finally(() => { refreshing = undefined; });
        return refreshing;
    };
    const acceptOperation = async (result, deadline) => {
        if (lifecycle.signal.aborted) return;
        operationReadError = '';
        if (result.operationId === audibleOperationId) {
            const cue = result.status === 'APPLIED' ? 'applied' : result.status === 'CANCELED' ? 'undo'
                : terminal.has(result.status) ? 'error' : 'accepted';
            const key = `${result.operationId}:${cue}`;
            if (!soundedResults.has(key)) { soundedResults.add(key); sound.play(cue); }
        }
        operation = result; unknownSubmission = null;
        if (terminal.has(result.status)) {
            forget();
            const settled = settleDraft(changes, draftOperationId, result);
            changes = settled.changes; needsReview = settled.needsReview;
            await refresh(false, deadline);
        }
        if (!lifecycle.signal.aborted) render();
    };
    const isRejected = error => ['400', '401', '403', '404', '409'].includes(error.message);
    const rejectSubmission = id => {
        unknownSubmission = null;
        forget();
        operation = { operationId: id, status: 'RECONFIRMATION_REQUIRED' };
        needsReview = true;
        operationReadError = '';
        sound.play('error');
        render();
    };
    const readOperation = async deadline => {
        const id = unknownSubmission?.operationId ?? operation?.operationId;
        if (!id || lifecycle.signal.aborted) return false;
        try {
            await acceptOperation(await request('Operation', 'GET', undefined, { operationId: id }, deadline), deadline);
            return true;
        } catch (error) {
            if (error.message === '404' && unknownSubmission) {
                try {
                    await acceptOperation(await request('Operation', 'POST', unknownSubmission, undefined, deadline), deadline);
                    return true;
                }
                catch (retryError) {
                    if (isRejected(retryError)) { rejectSubmission(id); return true; }
                }
            }
            return false;
        }
    };
    const pollOperation = deadline => {
        polling ??= readOperation(deadline).finally(() => { polling = undefined; });
        return polling;
    };
    const reportOperationReadError = message => {
        operationReadError = message;
        text('[data-editor-status]', message);
    };
    const pollInBackground = async () => {
        if (!unknownSubmission && !operation) return;
        if (!await pollOperation() && !lifecycle.signal.aborted)
            reportOperationReadError('適用結果を確認できません。再取得で確認してください。');
    };
    const setSubmission = count => {
        const overlay = q('[data-editor-submission]');
        submissionCount = count;
        viewer.inert = count > 0;
        overlay.hidden = count === 0;
        text('[data-editor-submission-count]', count ? `変更 ${count} 件` : '');
        if (count) overlay.querySelector('[role="status"]').focus({ preventScroll: true });
    };
    const sendChanges = async captured => {
        const deadline = AbortSignal.any([lifecycle.signal, AbortSignal.timeout(25000)]);
        submitting = true;
        invalidateConfirmation();
        operationReadError = '';
        text('[data-editor-feedback]', '');
        setSubmission(captured.changes.length);
        try {
            render();
            const refreshed = await refresh(false, deadline);
            deadline.throwIfAborted();
            if (!refreshed || reason() || needsReview || draft.error || unknownSubmission
                || operation && !terminal.has(operation.status) || captured.context !== draftContext(state)
                || JSON.stringify(captured.changes) !== JSON.stringify(changes)) {
                needsReview = true;
                return;
            }
            const payload = { operationId: crypto.randomUUID(), targetServerId: state.connection?.serverId,
                expectedDefinitionGenerationId: state.generationId, expectedPlayerStateVersion: state.stateRevision,
                action: 'BATCH', nodeId: 'batch', changes: captured.changes };
            audibleOperationId = payload.operationId;
            unknownSubmission = payload; draftOperationId = payload.operationId; remember(payload);
            try { await acceptOperation(await request('Operation', 'POST', payload, undefined, deadline), deadline); }
            catch (error) {
                if (isRejected(error)) rejectSubmission(payload.operationId);
                else if (!await pollOperation(deadline)) throw error;
            }
            while (unknownSubmission || operation && !terminal.has(operation.status)) {
                await new Promise(resolve => setTimeout(resolve, 1000));
                deadline.throwIfAborted();
                if (!await pollOperation(deadline)) throw deadline.reason ?? new Error('適用結果を取得できません。');
            }
        } catch {
            if (!lifecycle.signal.aborted) {
                reportOperationReadError(deadline.aborted
                    ? '結果の確認がタイムアウトしました。最新の状態を取得して確認してください。'
                    : '適用結果を確認できません。最新の状態を取得して確認してください。');
            }
        } finally {
            const restoreFocus = q('[data-editor-submission]')?.contains(document.activeElement);
            submitting = false;
            setSubmission(0);
            if (!lifecycle.signal.aborted) {
                render();
                if (restoreFocus) {
                    const review = q('[data-editor-batch-review]');
                    (review.disabled ? q('[data-editor-status]') : review)?.focus({ preventScroll: true });
                }
            }
        }
    };
    const showConfirmation = () => {
        confirmation = { context: baseline, changes: structuredClone(changes) };
        text('[data-editor-confirm-summary]', `${changes.length} 件の変更 ／ 必要 ${number(draft.goldCost)} Gold ／ 変更後 PP ${number(draft.points.pp)}`);
        const list = q('[data-editor-confirm-list]'); list.replaceChildren();
        for (const change of changes) {
            const node = state.tree.nodes.find(n => n.nodeId === change.nodeId), row = document.createElement('li');
            const statusLabel = node?.statusChoice?.options.find(option => option.status === change.selectedStatus)?.label;
            row.textContent = `${change.action === 'UNLOCK' ? '解放' : '解除'}：${node?.name || '再確認が必要なノード'}${change.sourceClassId ? ' ／ ' + (node?.cpSources ?? []).find(c => c.classId === change.sourceClassId)?.className : ''}${statusLabel ? ' ／ ' + statusLabel : ''}`;
            list.append(row);
        }
        q('[data-editor-confirm]').showModal();
    };
    const applyChanges = (next, cue) => {
        const candidate = createDraft(state, next);
        if (candidate.error) { text('[data-editor-operation-reason]', candidate.error); text('[data-editor-feedback]', candidate.error); sound.play('error'); return false; }
        if (!changes.length) baseline = draftContext(state);
        changes = next; operation = null; draftOperationId = null; invalidateConfirmation(); rebuildDraft(); render();
        text('[data-editor-feedback]', '変更案を更新しました。確認後にまとめて送信できます。');
        sound.play(cue); return true;
    };
    // Switching to a browse-only class rebuilds the viewer; keep using the live element.
    // The rebuilt viewer starts from the page's tree, so push the current draft states back into it.
    editor.addEventListener('skilltree:replaced', event => {
        viewer = event.detail;
        draftInputKey = '';
        rebuildDraft(); renderPreferences(); render();
    });
    editor.addEventListener('skilltree:select', event => {
        if (selectedId !== event.detail.nodeId) {
            sourceClassId = '';
            selectedStatus = '';
        }
        selectedId = event.detail.nodeId;
        renderSelection();
    });
    const runNodeAction = requestedAction => {
        renderSelection();
        const node = draft.tree.nodes.find(n => n.nodeId === selectedId);
        if (!node) return;
        const action = requestedAction ?? (node.isUnlocked ? 'RELOCK' : 'UNLOCK');
        if (Boolean(node.isUnlocked) === (action === 'UNLOCK')) return;
        const button = q('[data-editor-node-action]');
        if (button.disabled) {
            text('[data-editor-feedback]', q('[data-editor-node-actions-reason]').textContent);
            sound.play('error');
            return;
        }
        if (button.dataset.choice) {
            viewer.openDetails?.();
            q(`[data-editor-${button.dataset.choice}]`).focus();
            return;
        }
        const next = directNodeChanges(changes, node, action, sourceClassId || null, selectedStatus || null);
        if (next !== changes) applyChanges(next, next.length < changes.length ? 'undo' : action === 'UNLOCK' ? 'unlock' : 'relock');
    };
    editor.addEventListener('skilltree:activate', event => {
        if (event.detail && preferences.directionalClick) {
            runNodeAction(event.detail);
            return;
        }
        if (event.detail === 'UNLOCK') return;
        const menu = q('[data-editor-node-actions]');
        if (!menu.open) menu.showModal();
    });
    editor.addEventListener('change', event => {
        if (event.target.matches('[data-editor-source]')) sourceClassId = event.target.value;
        else if (event.target.matches('[data-editor-status-choice]')) selectedStatus = event.target.value;
        else return;
        renderSelection();
    });
    editor.addEventListener('click', async event => {
        const button = event.target.closest('button'); if (!button || button.disabled || submissionCount) return;
        if (button.matches('[data-editor-refresh]')) { await refresh(true); await pollInBackground(); }
        if (button.matches('[data-editor-node-action]')) q('[data-editor-node-actions]').close();
        if (button.matches('[data-editor-node-action], [data-editor-map-action], [data-editor-submit]')) runNodeAction();
        if (button.matches('[data-editor-undo], [data-editor-clear]') && !busy()) {
            changes = button.matches('[data-editor-clear]') ? [] : changes.slice(0, -1);
            if (!changes.length) { needsReview = false; baseline = draftContext(state); }
            invalidateConfirmation(); rebuildDraft(); render();
            text('[data-editor-feedback]', '変更案を戻しました。'); sound.play('undo');
        }
        if (button.matches('[data-editor-review]') && !busy() && !draft.error) { needsReview = false; baseline = draftContext(state); operation = null; draftOperationId = null; render(); }
        if (button.matches('[data-editor-batch-review]')) showConfirmation();
        if (button.matches('[data-editor-confirm-back]')) invalidateConfirmation();
        if (button.matches('[data-editor-cancel]') && operation && !submitting) {
            submitting = true; render();
            try { await acceptOperation(await request('Cancel', 'POST', undefined, { operationId: operation.operationId })); }
            catch { if (!lifecycle.signal.aborted) reportOperationReadError('取消結果を確認できません。再取得してください。'); }
            finally { submitting = false; if (!lifecycle.signal.aborted) render(); }
        }
        if (button.matches('[data-editor-confirm-send]') && confirmation && !busy()) {
            await sendChanges(confirmation);
        }
    });
    try { unknownSubmission = JSON.parse(sessionStorage.getItem(storageKey) || 'null'); } catch { unknownSubmission = null; }
    if (unknownSubmission?.changes) { changes = unknownSubmission.changes; draftOperationId = unknownSubmission.operationId; }
    else if (operation && !terminal.has(operation.status) && operation.changes) { changes = operation.changes; draftOperationId = operation.operationId; }
    selectedId ??= state.tree?.rootNodeId ?? state.tree?.nodes[0]?.nodeId;
    rebuildDraft(); render();
    if (unknownSubmission || operation) void pollInBackground();
    const refreshTimer = setInterval(async () => {
        if (document.hidden || !editor.getClientRects().length || submitting || viewer.isInteracting?.()) return;
        await refresh();
        if (!submitting && (unknownSubmission || operation && !terminal.has(operation.status))) await pollInBackground();
    }, 5000);
    page?.addEventListener('playerhub:dispose', () => {
        clearInterval(refreshTimer);
        lifecycle.abort();
    }, { once: true });
}
