import DefaultTheme from 'vitepress/theme';
import type { Theme } from 'vitepress';
import SkydiveDemo from './components/SkydiveDemo.vue';
import PlatformMatrix from './components/PlatformMatrix.vue';
import './custom.css';

export default {
  extends: DefaultTheme,
  enhanceApp({ app }) {
    app.component('SkydiveDemo', SkydiveDemo);
    app.component('PlatformMatrix', PlatformMatrix);
  },
} satisfies Theme;
