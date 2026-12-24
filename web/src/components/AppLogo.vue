<script setup lang="ts">
import {useId} from 'vue'

withDefaults(defineProps<{size?: number | string}>(), {size: 32})

const id = useId()
const ringId = `ot-ring-${id}`
const tickId = `ot-tick-${id}`
</script>

<template>
	<svg viewBox="3 3 42 42" :width="size" :height="size" aria-hidden="true">
		<defs>
			<linearGradient :id="ringId" gradientUnits="userSpaceOnUse" x1="8" y1="8" x2="40" y2="40">
				<stop offset="0%" stop-color="#329AF0" />
				<stop offset="100%" stop-color="#0B72D9" />
			</linearGradient>
			<linearGradient :id="tickId" gradientUnits="userSpaceOnUse" x1="38" y1="10" x2="18" y2="28">
				<stop offset="0%" stop-color="#FF4747" />
				<stop offset="100%" stop-color="#D41E26" />
			</linearGradient>
		</defs>
		<path class="logo-ring" d="M24 6.5A17.5 17.5 0 1 0 41.5 24" fill="none" :stroke="`url(#${ringId})`" stroke-width="5" stroke-linecap="butt" />
		<path class="logo-tick" d="M16.46 21.08L24.3 27.46L38.34 9.96" fill="none" :stroke="`url(#${tickId})`" stroke-width="5" stroke-linecap="butt" stroke-linejoin="round" />
	</svg>
</template>
