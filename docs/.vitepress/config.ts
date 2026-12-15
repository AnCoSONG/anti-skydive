import { defineConfig, type DefaultTheme } from 'vitepress';

const repo = 'https://github.com/AnCoSONG/anti-skydive';

// GitHub Pages serves project sites under /<repo>/; Vercel-style hosts serve from /.
function resolveBase(): string {
  const explicit = process.env.DOCS_BASE;
  if (explicit) return explicit.endsWith('/') ? explicit : `${explicit}/`;
  if (process.env.GITHUB_ACTIONS && process.env.GITHUB_REPOSITORY) {
    return `/${process.env.GITHUB_REPOSITORY.split('/')[1]}/`;
  }
  return '/';
}
const base = resolveBase();

function enSidebar(): DefaultTheme.Sidebar {
  return [
    {
      text: 'Guide',
      items: [
        { text: 'Introduction', link: '/guide/introduction' },
        { text: 'Getting Started (Web)', link: '/guide/getting-started' },
        { text: 'Concepts', link: '/guide/concepts' },
        { text: 'Interactive Demo', link: '/guide/demo' },
        { text: 'Benchmark', link: '/guide/benchmark' },
      ],
    },
    {
      text: 'Platforms',
      items: [
        { text: 'Web', link: '/guide/getting-started' },
        { text: 'React', link: '/api/react' },
        { text: 'Node / server', link: '/api/node' },
        { text: 'iOS', link: '/platforms/ios' },
        { text: 'Android', link: '/platforms/android' },
        { text: 'Cross-platform contract', link: '/guide/contract' },
      ],
    },
    {
      text: 'API Reference',
      items: [
        { text: 'Core (@anti-skydive/core)', link: '/api/' },
        { text: 'Detectors', link: '/api/detectors' },
        { text: '@anti-skydive/react', link: '/api/react' },
        { text: '@anti-skydive/node', link: '/api/node' },
      ],
    },
    {
      text: 'Recipes',
      items: [{ text: 'Handling skydives (R&D playbook)', link: '/recipes/' }],
    },
    { text: 'FAQ', link: '/faq' },
  ];
}

function zhSidebar(): DefaultTheme.Sidebar {
  return [
    {
      text: '指南',
      items: [
        { text: '介绍', link: '/zh/guide/introduction' },
        { text: '快速开始（Web）', link: '/zh/guide/getting-started' },
        { text: '核心概念', link: '/zh/guide/concepts' },
        { text: '交互演示', link: '/zh/guide/demo' },
        { text: '基准测试', link: '/zh/guide/benchmark' },
      ],
    },
    {
      text: '平台',
      items: [
        { text: 'Web', link: '/zh/guide/getting-started' },
        { text: 'iOS', link: '/zh/platforms/ios' },
        { text: 'Android', link: '/zh/platforms/android' },
        { text: '跨平台契约（英文）', link: '/guide/contract' },
      ],
    },
    {
      text: 'API 参考',
      items: [{ text: 'API 概览', link: '/zh/api/' }],
    },
    {
      text: '实践方案',
      items: [{ text: '研发侧处理方案', link: '/zh/recipes/' }],
    },
    { text: '常见问题', link: '/zh/faq' },
  ];
}

export default defineConfig({
  title: 'anti-skydive',
  description: 'Detect superhuman, agent-speed UI operations and raise one global, well-typed error.',
  base,
  cleanUrls: true,
  srcExclude: ['snippets/**'],
  markdown: {
    config(md) {
      const tableOpen = md.renderer.rules.table_open;
      const tableClose = md.renderer.rules.table_close;
      md.renderer.rules.table_open = (tokens, idx, options, env, self) => {
        const open = tableOpen ? tableOpen(tokens, idx, options, env, self) : self.renderToken(tokens, idx, options);
        return `<div class="vp-table-wrap" tabindex="0">\n${open}`;
      };
      md.renderer.rules.table_close = (tokens, idx, options, env, self) => {
        const close = tableClose ? tableClose(tokens, idx, options, env, self) : self.renderToken(tokens, idx, options);
        return `${close}\n</div>`;
      };
    },
  },
  lastUpdated: false,
  head: [
    ['link', { rel: 'icon', type: 'image/svg+xml', href: `${base}logo.svg` }],
    ['meta', { name: 'theme-color', content: '#6366f1' }],
    ['meta', { property: 'og:title', content: 'anti-skydive' }],
    ['meta', { property: 'og:description', content: 'Catch computer-use agents operating your UI at 26x human speed.' }],
  ],
  themeConfig: {
    logo: '/logo.svg',
    socialLinks: [{ icon: 'github', link: repo }],
    search: { provider: 'local' },
  },
  locales: {
    root: {
      label: 'English',
      lang: 'en-US',
      themeConfig: {
        nav: [
          { text: 'Guide', link: '/guide/getting-started' },
          { text: 'Demo', link: '/guide/demo' },
          { text: 'Benchmark', link: '/guide/benchmark' },
          {
            text: 'Platforms',
            items: [
              { text: 'Web', link: '/guide/getting-started' },
              { text: 'React', link: '/api/react' },
              { text: 'Node', link: '/api/node' },
              { text: 'iOS', link: '/platforms/ios' },
              { text: 'Android', link: '/platforms/android' },
            ],
          },
          { text: 'API', link: '/api/' },
          { text: 'Recipes', link: '/recipes/' },
          { text: 'v0.1.1', items: [{ text: 'Changelog', link: `${repo}/blob/main/CHANGELOG.md` }] },
        ],
        sidebar: enSidebar(),
        footer: {
          message: 'Released under the MIT License.',
          copyright: 'Copyright © 2026 anti-skydive contributors',
        },
        editLink: { pattern: `${repo}/edit/main/docs/:path`, text: 'Edit this page' },
      },
    },
    zh: {
      label: '简体中文',
      lang: 'zh-CN',
      link: '/zh/',
      description: '检测超人速度的 UI 操作，并抛出统一、类型完备的全局错误。',
      themeConfig: {
        nav: [
          { text: '指南', link: '/zh/guide/getting-started' },
          { text: '演示', link: '/zh/guide/demo' },
          { text: '基准', link: '/zh/guide/benchmark' },
          {
            text: '平台',
            items: [
              { text: 'Web', link: '/zh/guide/getting-started' },
              { text: 'iOS', link: '/zh/platforms/ios' },
              { text: 'Android', link: '/zh/platforms/android' },
            ],
          },
          { text: 'API', link: '/zh/api/' },
          { text: '实践方案', link: '/zh/recipes/' },
        ],
        sidebar: zhSidebar(),
        outline: { label: '本页目录' },
        docFooter: { prev: '上一页', next: '下一页' },
        darkModeSwitchLabel: '外观',
        returnToTopLabel: '回到顶部',
        sidebarMenuLabel: '菜单',
        footer: {
          message: '基于 MIT 许可发布',
          copyright: '版权所有 © 2026 anti-skydive 贡献者',
        },
      },
    },
  },
});
