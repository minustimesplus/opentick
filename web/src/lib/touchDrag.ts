// Press-and-hold dragging for touch screens, where HTML drag and drop doesn't
// work: hold a task (or the + button) still for a moment, then drag it onto a
// matrix quadrant. Lifting a held finger without moving counts as a long
// press instead, which opens the task menu as before.

import {ref} from 'vue'

const HOLD_MS = 380
const SLOP = 10

export interface TouchDragState {
	/** What is being dragged: a task id, or 'new' for the + button. */
	item: number | 'new'
	x: number
	y: number
	label: string
	/** Quadrant id under the finger. */
	over: number | null
}

export const touchDrag = ref<TouchDragState | null>(null)

function quadrantAt(x: number, y: number): number | null {
	const el = document.elementFromPoint(x, y)?.closest('[data-quadrant]') as HTMLElement | null
	return el ? Number(el.dataset.quadrant) : null
}

/**
 * Starts tracking a touch on `pointerdown`. `onDrop` gets the quadrant the
 * item was dropped on; `onHold` runs for a hold that didn't move; `onTap`
 * for a quick tap (only used by the + button).
 */
export function startTouchDrag(
	e: PointerEvent,
	item: number | 'new',
	label: string,
	handlers: {onDrop: (quadrant: number) => void, onHold?: (x: number, y: number) => void, onTap?: () => void},
) {
	if (e.pointerType === 'mouse') return
	const x0 = e.clientX
	const y0 = e.clientY
	let held = false
	let moved = false
	const timer = window.setTimeout(() => {
		held = true
		touchDrag.value = {item, x: x0, y: y0, label, over: quadrantAt(x0, y0)}
		navigator.vibrate?.(15)
	}, HOLD_MS)

	// While dragging, stop the page from scrolling; before the hold, let it.
	const onTouchMove = (ev: TouchEvent) => {
		if (held) ev.preventDefault()
	}
	const onMove = (ev: PointerEvent) => {
		const dist = Math.hypot(ev.clientX - x0, ev.clientY - y0)
		if (!held) {
			if (dist > SLOP) cleanup()
			return
		}
		if (dist > SLOP) moved = true
		touchDrag.value = {item, x: ev.clientX, y: ev.clientY, label, over: quadrantAt(ev.clientX, ev.clientY)}
	}
	const onUp = (ev: PointerEvent) => {
		const wasHeld = held
		const over = touchDrag.value?.over ?? null
		cleanup()
		if (!wasHeld) {
			if (ev.type === 'pointerup') handlers.onTap?.()
			return
		}
		if (!moved) handlers.onHold?.(ev.clientX, ev.clientY)
		else if (over !== null) handlers.onDrop(over)
	}
	// A long press on a link or text would open the browser's own menu.
	const onContext = (ev: Event) => ev.preventDefault()
	function cleanup() {
		window.clearTimeout(timer)
		touchDrag.value = null
		window.removeEventListener('pointermove', onMove)
		window.removeEventListener('pointerup', onUp)
		window.removeEventListener('pointercancel', onUp)
		window.removeEventListener('touchmove', onTouchMove)
		window.removeEventListener('contextmenu', onContext, true)
	}
	window.addEventListener('pointermove', onMove)
	window.addEventListener('pointerup', onUp)
	window.addEventListener('pointercancel', onUp)
	window.addEventListener('touchmove', onTouchMove, {passive: false})
	window.addEventListener('contextmenu', onContext, true)
}
