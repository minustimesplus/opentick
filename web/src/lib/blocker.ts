import type {BlockList, BlockLocks} from './desktop'
import {fmtDayMonth, fmtTime} from './dates'
import {t, type MessageKey} from './i18n'

const ERRORS: Record<string, MessageKey> = {
	wrong_password: 'blkErrPassword',
	wrong_text: 'blkErrText',
	locked_timer: 'blkErrLocked',
	locked_restart: 'blkErrLocked',
	locked_delay: 'blkErrLocked',
	locked_edit: 'blkLockedEdit',
	needs_end: 'blkErrNeedsEnd',
	protected: 'blkErrProtected',
	too_many: 'blkErrTooMany',
	unreachable: 'blkUnreachable',
}

/** The helper's error code in words. */
export function blockerError(code: string): string {
	return ERRORS[code] ? t(ERRORS[code]) : t('blkErrFailed', {message: code})
}

export function hasLock(l: BlockLocks): boolean {
	return l.timer || l.restart || l.delay_minutes > 0 || l.random_text > 0 || l.has_password
}

export function lockChips(l: BlockLocks): string[] {
	const out: string[] = []
	if (l.timer) out.push(t('blkChipTimer'))
	if (l.restart) out.push(t('blkChipRestart'))
	if (l.delay_minutes) out.push(t('blkChipDelay', {n: l.delay_minutes}))
	if (l.random_text) out.push(t('blkChipText', {n: l.random_text}))
	if (l.has_password) out.push(t('blkChipPassword'))
	return out
}

/** "14:25", or with the day when it is not today. */
export function fmtMoment(iso: string): string {
	const d = new Date(iso)
	return d.toDateString() === new Date().toDateString() ? fmtTime(d) : `${fmtDayMonth(d)} ${fmtTime(d)}`
}

export function contents(l: BlockList): string {
	const parts: string[] = []
	if (l.sites.length) parts.push(l.sites.length === 1 ? t('blkOneSite') : t('blkSitesCount', {n: l.sites.length}))
	if (l.apps.length) parts.push(l.apps.length === 1 ? t('blkOneApp') : t('blkAppsCount', {n: l.apps.length}))
	return parts.join(' · ') || t('blkNothing')
}
