export type TabShortcutAction = 'close-tab' | 'next-tab' | 'prev-tab'

export interface ResolvedTabShortcut {
  action: TabShortcutAction
  repeat: boolean
}

export const innerTabShortcutEvent = 'astral-editor-inner-tab-shortcut'

export function resolveTabShortcut(event: KeyboardEvent): ResolvedTabShortcut | null {
  if (event.defaultPrevented || event.isComposing || event.altKey) return null
  if (!(event.ctrlKey || event.metaKey)) return null
  const key = event.key.toLowerCase()
  if (!event.shiftKey && (key === 'w' || key === 'f4')) {
    return { action: 'close-tab', repeat: event.repeat }
  }
  if (key === 'tab') {
    return { action: event.shiftKey ? 'prev-tab' : 'next-tab', repeat: event.repeat }
  }
  if (!event.shiftKey && key === 'pagedown') {
    return { action: 'next-tab', repeat: event.repeat }
  }
  if (!event.shiftKey && key === 'pageup') {
    return { action: 'prev-tab', repeat: event.repeat }
  }
  return null
}

export function hasBlockingModal(doc: Document): boolean {
  return Array.from(doc.querySelectorAll<HTMLElement>('.modal-backdrop, [role="dialog"][aria-modal="true"]'))
    .some(element => !element.closest('[hidden]'))
}

export function dispatchInnerTabShortcut(targetWindow: Window, action: TabShortcutAction): boolean {
  const shortcutEvent = new CustomEvent<TabShortcutAction>(innerTabShortcutEvent, {
    detail: action,
    cancelable: true,
  })
  targetWindow.dispatchEvent(shortcutEvent)
  return shortcutEvent.defaultPrevented
}
