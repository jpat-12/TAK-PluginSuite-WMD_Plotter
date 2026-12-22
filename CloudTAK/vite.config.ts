import { definePlugin } from '@tak-ps/plugin';

export default definePlugin({
    name: 'WMD Plotter',
    logo: 'lib/logo.svg',
    cloudtak: '>=14.7.0', // api.settings, which holds the shared feed
});
