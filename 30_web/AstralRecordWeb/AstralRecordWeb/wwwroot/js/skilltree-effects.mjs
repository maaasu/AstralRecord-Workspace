const skillLabel = 'スキル習得　';
const formats = new Map();

// クラス別APIの DisplayEffects と同じ桁数・丸めで、実行中のツリーの数値を表示する。
function statusLine(effect) {
    const scalar = effect.modifierType === 'SCALAR';
    const value = scalar ? effect.value * 100 : effect.value;
    const places = scalar ? (Number.isInteger(value) ? 0 : 2)
        : Number.isInteger(effect.decimalPlaces) ? Math.max(0, Math.min(10, effect.decimalPlaces)) : 0;
    const key = scalar ? `percent-${places}` : places;
    if (!formats.has(key)) formats.set(key, new Intl.NumberFormat('en-US', {
        minimumFractionDigits: places, maximumFractionDigits: places, useGrouping: !scalar,
    }));
    const suffix = scalar ? '%' : effect.suffix ?? '';
    return `${effect.displayName} ${value > 0 ? '+' : ''}${formats.get(key).format(value)}${suffix}`;
}

export function nodeEffects(node) {
    const existing = node.displayEffects?.filter(line => line?.trim());
    if (existing?.length) return existing.map(line => line.replace(/^-\s+/, skillLabel));

    const statuses = [], skills = [];
    for (const effect of node.effects ?? []) {
        if (!effect?.displayName) continue;
        if (effect.type === 'skill') skills.push(skillLabel + effect.displayName);
        if (effect.type === 'status' && Number.isFinite(effect.value)) statuses.push(statusLine(effect));
    }
    const options = node.statusChoice?.options?.filter(option => option.label);
    if (options?.length) {
        const selected = options.find(option => option.status === node.selectedStatus);
        statuses.push(selected ? `選択: ${selected.label}` : `解放時に1つ選ぶ: ${options.map(option => option.label).join(' / ')}`);
    }
    return statuses.concat(skills);
}

export function nodeKind(node, rootNodeId) {
    if ((rootNodeId != null && node.nodeId === rootNodeId) || node.tags?.includes('root')) return 'root';
    // タグのない配信世代や閲覧用のクラス別データでも、増加と減少を伴うノードを区別する。
    const lines = node.displayEffects?.length ? node.displayEffects : nodeEffects(node);
    if (node.tags?.includes('keystone') || (lines.some(line => / \+\d/.test(line)) && lines.some(line => / -\d/.test(line)))) return 'keystone';
    if (node.statusChoice || lines.some(line => /^(選択:|解放時に1つ選ぶ:)/.test(line))) return 'choice';
    if (node.effects?.some(effect => effect.type === 'skill') || lines.some(line => line.startsWith(skillLabel) || /^-\s/.test(line))) return 'skill';
    if (node.effects?.some(effect => effect.type === 'status') || lines.some(line => / [+-]?\d/.test(line))) return 'status';
    return 'other';
}
