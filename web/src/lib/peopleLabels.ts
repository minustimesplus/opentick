import type {ContactSource} from '@/api/types'
import type {MessageKey} from './i18n'
import type {CompletenessField} from './people'

export const COMPLETENESS_LABELS: Record<CompletenessField, MessageKey> = {
	location: 'contactLocation',
	company: 'contactCompany',
	photo: 'statsPhoto',
	linkedin: 'contactLinkedin',
	experience: 'contactExperience',
	education: 'contactEducation',
	email: 'email',
	phone: 'contactPhone',
	birthday: 'contactBirthday',
}

export const FACET_FIELDS: {key: 'school' | 'company' | 'location', label: MessageKey}[] = [
	{key: 'school', label: 'contactSchool'},
	{key: 'company', label: 'contactCompany'},
	{key: 'location', label: 'contactLocation'},
]

/** How a contact came in, inside "Added via {source}". */
export const SOURCE_LABELS: Record<ContactSource, MessageKey> = {
	manual: 'contactSourceManual',
	csv: 'contactSourceCsv',
	vcard: 'vcardTitle',
	linkedin: 'contactSourceLinkedin',
	brightdata: 'contactSourceBrightdata',
}
