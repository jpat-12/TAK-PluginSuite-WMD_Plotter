<template>
    <div
        class='w-100 d-flex flex-column'
        style='height: calc(100vh - 64px)'
    >
        <div class='bg-dark border-bottom border-light d-flex align-items-center py-2 px-2 flex-shrink-0'>
            <TablerIconButton
                title='Close Menu'
                @click='router.push("/")'
            >
                <IconCircleX
                    :size='32'
                    stroke='1'
                />
            </TablerIconButton>
            <div class='strong user-select-none px-2 flex-grow-1'>
                WMD Plotter
            </div>
            <TablerIconButton
                v-if='s.source'
                title='Refresh now'
                @click='refresh'
            >
                <IconRefresh
                    :size='28'
                    stroke='1'
                />
            </TablerIconButton>
        </div>

        <div class='overflow-y-auto flex-grow-1 p-2'>
            <div
                v-if='outOfDate'
                class='alert alert-danger py-2 mb-2'
                role='alert'
            >
                <strong>Out of date.</strong> These zones are from {{ clock(s.updatedAt) }} ({{ age }} ago).
            </div>
            <div
                v-if='s.problem'
                class='alert alert-warning py-2 mb-2'
                role='alert'
            >
                {{ s.problem }}
            </div>

            <template v-if='s.source'>
                <div class='small text-secondary mb-2'>
                    {{ s.server }} · {{ s.source === 'shared' ? 'shared by your administrator' : 'your own feed' }}
                    <br>
                    <span v-if='s.updatedAt && !outOfDate'>Updated {{ clock(s.updatedAt) }}, refreshes every 30 s</span>
                    <span v-else-if='s.loading'>Loading…</span>
                </div>

                <div
                    v-for='group in groups'
                    :key='group.name'
                    class='card card-sm mb-2'
                >
                    <div class='card-body p-2'>
                        <label class='form-check mb-1'>
                            <input
                                class='form-check-input'
                                type='checkbox'
                                :checked='!s.hiddenGroups.includes(group.name)'
                                @change='toggleGroup(group.name)'
                            >
                            <span class='form-check-label fw-bold'>{{ group.name }}</span>
                        </label>
                        <div
                            v-for='overlay in group.overlays'
                            :key='overlay.properties.index'
                            class='mb-1'
                        >
                            <button
                                type='button'
                                class='btn btn-sm w-100 justify-content-start text-start'
                                title='Zoom to this overlay'
                                @click='zoom([overlay])'
                            >
                                <span
                                    class='d-inline-block rounded-1 me-2 flex-shrink-0'
                                    :style='swatch(overlay)'
                                />
                                <span class='text-break text-wrap'>{{ overlay.properties.name }}</span>
                            </button>
                            <div
                                v-if='overlay.properties.detail'
                                class='small text-secondary px-1 mt-1'
                                style='white-space: pre-line'
                            >
                                {{ overlay.properties.detail }}
                            </div>
                        </div>
                    </div>
                </div>

                <div
                    v-if='s.overlays.length'
                    class='btn-list mb-2'
                >
                    <button
                        type='button'
                        class='btn btn-sm btn-primary'
                        @click='zoom(s.overlays)'
                    >
                        Zoom to all
                    </button>
                    <button
                        v-if='outOfDate'
                        type='button'
                        class='btn btn-sm btn-danger'
                        @click='clear'
                    >
                        Take old zones off the map
                    </button>
                </div>
                <div
                    v-if='s.overlays.length'
                    class='small text-secondary mb-3'
                >
                    Model estimates for planning only, not official emergency guidance.
                </div>
            </template>
            <div
                v-else
                class='text-secondary mb-2'
            >
                No feed set. Add your own below, or ask a CloudTAK administrator to share one.
            </div>

            <details
                class='mt-2'
                :open='!s.source'
            >
                <summary class='fw-bold mb-2'>
                    Feed settings
                </summary>
                <div class='small text-secondary mb-2'>
                    Sign in to WMD Plotter and open <code>/kml/network.kml</code> on that server. It
                    downloads a small file: choose it here, or paste the address inside it.
                </div>
                <input
                    class='form-control form-control-sm mb-2'
                    type='file'
                    accept='.kml'
                    aria-label='Network link file'
                    @change='readFile'
                >
                <input
                    v-model='address'
                    class='form-control form-control-sm mb-2'
                    type='password'
                    autocomplete='off'
                    aria-label='Feed address'
                    placeholder='https://wmd.example.com/kml/live/….kml'
                >
                <label class='form-check mb-2'>
                    <input
                        v-model='remember'
                        class='form-check-input'
                        type='checkbox'
                    >
                    <span class='form-check-label'>Remember on this device</span>
                </label>
                <div class='btn-list'>
                    <button
                        type='button'
                        class='btn btn-sm btn-primary'
                        :disabled='!address.trim()'
                        @click='useOwn'
                    >
                        Use this feed
                    </button>
                    <button
                        v-if='isAdmin'
                        type='button'
                        class='btn btn-sm'
                        :disabled='!address.trim()'
                        @click='share(address)'
                    >
                        Share with everyone
                    </button>
                    <button
                        v-if='s.source === "own"'
                        type='button'
                        class='btn btn-sm'
                        @click='stopOwnFeed'
                    >
                        Forget my feed
                    </button>
                    <button
                        v-if='isAdmin && s.source === "shared"'
                        type='button'
                        class='btn btn-sm btn-danger'
                        @click='share(null)'
                    >
                        Stop sharing
                    </button>
                </div>
                <div class='small text-secondary mt-2'>
                    The address works like a password for that person's overlays.
                    <template v-if='isAdmin'>
                        Sharing it lets every CloudTAK user on this server read it.
                    </template>
                </div>
                <div
                    v-if='formError'
                    class='text-danger small mt-2'
                    role='alert'
                >
                    {{ formError }}
                </div>
            </details>
        </div>
    </div>
</template>

<script setup lang='ts'>
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { TablerIconButton } from '@tak-ps/vue-tabler';
import { IconCircleX, IconRefresh } from '@tabler/icons-vue';
import { parseFeed, feedUrl } from './feed.ts';
import { boundsOf, type Overlay } from './kml.ts';
import { zoomTo } from './map-layers.ts';
import {
    chooseFeed, clear, outOfDate, overlayState as s, pluginApi, refresh, shareFeed, stopOwnFeed, toggleGroup, useOwnFeed,
} from './overlays.ts';

const NOT_A_FEED = 'That holds no WMD Plotter feed address (…/kml/live/….kml).';

const router = useRouter();
const address = ref('');
const remember = ref(false);
const formError = ref('');
const isAdmin = ref(false);

const groups = computed(() => {
    const byName = new Map<string, Overlay[]>();
    for (const overlay of s.overlays) {
        const { group } = overlay.properties;
        byName.set(group, [...(byName.get(group) ?? []), overlay]);
    }
    return Array.from(byName, ([name, overlays]) => ({ name, overlays }));
});

const age = computed(() => {
    const minutes = Math.floor((s.now - (s.updatedAt ?? s.now)) / 60_000);
    if (minutes < 1) return 'under a minute';
    return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
});

function clock(time: number | null): string {
    return time === null ? 'an unknown time' : new Date(time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

function swatch({ properties, geometry }: Overlay) {
    return {
        width: '16px',
        height: '16px',
        border: `2px solid ${properties.color}`,
        background: geometry.type === 'Polygon' ? properties.fill : geometry.type === 'Point' ? properties.color : 'transparent',
    };
}

function zoom(overlays: Overlay[]): void {
    const bounds = boundsOf(overlays);
    if (bounds) zoomTo(pluginApi(), bounds);
}

async function readFile(event: Event): Promise<void> {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    const feed = file.size < 100_000 ? parseFeed(await file.text()) : null;
    address.value = feed ? feedUrl(feed) : '';
    formError.value = feed ? '' : NOT_A_FEED;
}

function useOwn(): void {
    formError.value = useOwnFeed(address.value, remember.value) ? '' : NOT_A_FEED;
    if (!formError.value) address.value = '';
}

async function share(text: string | null): Promise<void> {
    try {
        formError.value = await shareFeed(text) ? '' : NOT_A_FEED;
        if (!formError.value) address.value = '';
    } catch (err) {
        formError.value = (err as Error).message;
    }
}

onMounted(async () => {
    // Only hides buttons that would fail: the server decides who may share.
    isAdmin.value = Boolean(await pluginApi().profile.get('system_admin').catch(() => false));
    if (!s.source) await chooseFeed();
});
</script>
