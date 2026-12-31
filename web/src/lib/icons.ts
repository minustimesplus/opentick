import {h} from 'vue'
import {createLucideIcon} from 'lucide-vue-next'

// Nav-rail icons drawn after TickTick's: solid shapes with the details cut
// out (even-odd fill), rather than Lucide's outlines.
const solid = {fill: 'currentColor', stroke: 'none', 'fill-rule': 'evenodd'}

export const TasksIcon = createLucideIcon('rail-tasks', [
	['path', {
		...solid,
		key: 'box',
		d: 'M7 3h10a4 4 0 0 1 4 4v10a4 4 0 0 1-4 4H7a4 4 0 0 1-4-4V7a4 4 0 0 1 4-4z'
			+ 'M8.1 11.4 10.5 13.8l5.4-5.4a.85.85 0 0 1 1.2 1.2L10.5 16.2l-3.6-3.6a.85.85 0 0 1 1.2-1.2z',
	}],
])

// Four petals, each a circle with its inner corner squared off.
export const MatrixIcon = createLucideIcon('rail-matrix', [
	['path', {...solid, key: 'tl', d: 'M11.2 11.2H7.1A4.1 4.1 0 0 1 3 7.1a4.1 4.1 0 0 1 4.1-4.1 4.1 4.1 0 0 1 4.1 4.1z'}],
	['path', {...solid, key: 'tr', d: 'M12.8 11.2V7.1A4.1 4.1 0 0 1 16.9 3 4.1 4.1 0 0 1 21 7.1a4.1 4.1 0 0 1-4.1 4.1z'}],
	['path', {...solid, key: 'bl', d: 'M11.2 12.8v4.1A4.1 4.1 0 0 1 7.1 21 4.1 4.1 0 0 1 3 16.9a4.1 4.1 0 0 1 4.1-4.1z'}],
	['path', {...solid, key: 'br', d: 'M12.8 12.8h4.1a4.1 4.1 0 0 1 4.1 4.1 4.1 4.1 0 0 1-4.1 4.1 4.1 4.1 0 0 1-4.1-4.1z'}],
])

const dot = (x: number, y: number) => `M${x - 1} ${y - 1}h2v2h-2z`

export const CalendarIcon = createLucideIcon('rail-calendar', [
	['path', {...solid, key: 'head', d: 'M3 7.2V7a3.5 3.5 0 0 1 3.5-3.5h11A3.5 3.5 0 0 1 21 7v.2z'}],
	['path', {
		...solid,
		key: 'body',
		d: 'M3 8.6h18V17a3.5 3.5 0 0 1-3.5 3.5h-11A3.5 3.5 0 0 1 3 17z'
			+ dot(8, 12.4) + dot(12, 12.4) + dot(16, 12.4) + dot(8, 16.4) + dot(12, 16.4),
	}],
])

// A streak flame: a solid flame with a smaller inner flame cut out.
export const HabitIcon = createLucideIcon('rail-habit', [
	['path', {
		...solid,
		key: 'flame',
		d: 'M12.3 2.2c.5 2.7 2.2 4.3 3.9 6.1 1.8 1.9 3.3 3.9 3.3 6.6a7.5 7.5 0 0 1-15 0c0-2.5 1.1-4.5 2.8-6 .3 1.5 1 2.6 2.2 3.2-.1-3.6.8-7 2.8-9.9z'
			+ 'M12 12.6c1.7 1.8 3.2 3.2 3.2 5.1a3.2 3.2 0 0 1-6.4 0c0-1.9 1.5-3.3 3.2-5.1z',
	}],
])

// An hourglass: two solid bulbs meeting at the neck, between a top and a bottom bar.
export const CountdownIcon = createLucideIcon('rail-countdown', [
	['path', {...solid, key: 'top', d: 'M5.5 2.5h13a1.2 1.2 0 0 1 0 2.4h-13a1.2 1.2 0 0 1 0-2.4z'}],
	['path', {...solid, key: 'bottom', d: 'M5.5 19.1h13a1.2 1.2 0 0 1 0 2.4h-13a1.2 1.2 0 0 1 0-2.4z'}],
	['path', {...solid, key: 'upper', d: 'M7 6.3h10v1c0 2-1.5 3.5-3.6 4.7l-1.4.6-1.4-.6C8.5 10.8 7 9.3 7 7.3z'}],
	['path', {...solid, key: 'lower', d: 'M12 12.6l1.4.6c2.1 1.2 3.6 2.7 3.6 4.7v.4H7v-.4c0-2 1.5-3.5 3.6-4.7z'}],
])

// Two people: a head and shoulders in front, a second person behind to the right.
export const PeopleIcon = createLucideIcon('rail-people', [
	['path', {...solid, key: 'head', d: 'M9 3.5a4 4 0 1 1 0 8 4 4 0 0 1 0-8z'}],
	['path', {...solid, key: 'body', d: 'M9 13.2c3.9 0 7 2.4 7 5.6 0 1-.8 1.7-1.8 1.7H3.8c-1 0-1.8-.7-1.8-1.7 0-3.2 3.1-5.6 7-5.6z'}],
	['path', {
		...solid,
		key: 'second',
		d: 'M15.6 4.2a3.4 3.4 0 0 1 0 6.6 5.6 5.6 0 0 0 0-6.6z'
			+ 'M17.4 13.6c2.7.6 4.6 2.6 4.6 5.2 0 1-.8 1.7-1.8 1.7h-2.5c.2-.5.3-1.1.3-1.7 0-2-.9-3.8-2.4-5.1.6-.1 1.2-.2 1.8-.1z',
	}],
])

// A stopwatch: a disc with a hand cut out, under a crown button.
export const FocusIcon = createLucideIcon('rail-focus', [
	['path', {...solid, key: 'crown', d: 'M10 1.5h4a1 1 0 0 1 0 2h-4a1 1 0 0 1 0-2z'}],
	['path', {
		...solid,
		key: 'face',
		d: 'M12 4.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17z'
			+ 'M11.1 8.2v5.2l3.4 2.1a.9.9 0 0 0 .95-1.5l-2.55-1.6V8.2a.9.9 0 0 0-1.8 0z',
	}],
])

// A shield with a bar cut out, like a no-entry sign.
export const BlockerIcon = createLucideIcon('rail-blocker', [
	['path', {
		...solid,
		key: 'shield',
		d: 'M12 2.2l7.4 2.7a1.3 1.3 0 0 1 .85 1.2v5.4c0 5-3.4 8.7-8.25 10.3C7.15 20.2 3.75 16.5 3.75 11.5V6.1a1.3 1.3 0 0 1 .85-1.2z'
			+ 'M8.4 10.4a1.1 1.1 0 0 0 0 2.2h7.2a1.1 1.1 0 0 0 0-2.2z',
	}],
])

export const SearchIcon = createLucideIcon('rail-search', [
	['circle', {cx: '11', cy: '11', r: '7', 'stroke-width': '2.4', key: 'lens'}],
	['path', {d: 'm16.2 16.2 4.3 4.3', 'stroke-width': '2.6', key: 'handle'}],
])

export const BellIcon = createLucideIcon('rail-bell', [
	['path', {
		...solid,
		key: 'body',
		d: 'M12 2.2a1.3 1.3 0 0 1 1.3 1.3v.6a6.2 6.2 0 0 1 4.9 6.1v4.2l1.7 2.3a.9.9 0 0 1-.7 1.4H4.8a.9.9 0 0 1-.7-1.4l1.7-2.3v-4.2a6.2 6.2 0 0 1 4.9-6.1v-.6A1.3 1.3 0 0 1 12 2.2z',
	}],
	['path', {...solid, key: 'clapper', d: 'M9.4 19.4h5.2a2.6 2.6 0 0 1-5.2 0z'}],
])

// A solid disc with the question mark cut out. Lucide icons are flat lists of
// shapes, so the cut-out mask needs a hand-built SVG.
export function HelpIcon(props: {size?: number}) {
	const size = props.size ?? 24
	return h('svg', {width: size, height: size, viewBox: '0 0 24 24', fill: 'none'}, [
		h('mask', {id: 'rail-help-cut'}, [
			h('rect', {width: 24, height: 24, fill: '#fff'}),
			h('path', {
				d: 'M9.5 9.3a2.6 2.6 0 1 1 3.6 2.4c-.7.3-1.1.9-1.1 1.6v.5',
				stroke: '#000',
				'stroke-width': 2.2,
				'stroke-linecap': 'round',
			}),
			h('circle', {cx: 12, cy: 17.1, r: 1.3, fill: '#000'}),
		]),
		h('circle', {cx: 12, cy: 12, r: 10, fill: 'currentColor', mask: 'url(#rail-help-cut)'}),
	])
}
HelpIcon.props = ['size']
