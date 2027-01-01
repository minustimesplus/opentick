<script setup lang="ts">
// The Blocker as its own page, for when the Focus view (where it normally lives) is turned off.
import {ref} from 'vue'
import {Plus} from 'lucide-vue-next'
import BlockerPanel from '@/components/blocker/BlockerPanel.vue'
import {t} from '@/lib/i18n'
import {useBlocker} from '@/stores/blocker'

const store = useBlocker()
const panel = ref<InstanceType<typeof BlockerPanel> | null>(null)
</script>

<template>
	<div class="blocker-view">
		<header class="head">
			<h1>{{ t('blocker') }}</h1>
			<button v-if="store.setup === 'ready'" class="icon-btn" :title="t('blkAddList')" @click="panel?.add()"><Plus :size="20" /></button>
		</header>
		<BlockerPanel ref="panel" />
	</div>
</template>

<style scoped>
.blocker-view {
	display: flex;
	flex-direction: column;
	height: 100%;
	max-width: 900px;
	margin: 0 auto;
	padding: 0 24px 24px;
}

.head {
	display: flex;
	align-items: center;
	height: 72px;
	padding: 0 4px;
	flex-shrink: 0;
}

h1 {
	flex: 1;
	margin: 0;
	font-size: 22px;
	font-weight: 700;
}

@media (max-width: 767px) {
	.blocker-view {
		padding: 0 10px 10px;
	}

	.head {
		height: 56px;
	}
}
</style>
