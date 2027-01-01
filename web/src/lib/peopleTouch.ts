import {t} from './i18n'

/** "12 days overdue", for what touchDueIn returns. */
export function touchLabel(due: number): string {
	if (due === 0) return t('keepInTouchDueToday')
	return due < 0 ? t('keepInTouchOverdue', {n: -due}) : t('keepInTouchDue', {n: due})
}
