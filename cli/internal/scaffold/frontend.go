package scaffold

// The frontend of a new application: Inertia with React, TypeScript and Tailwind, built by
// Vite. The layout is the one Laravel's own starters use, so the stock @inertiajs/react,
// @inertiajs/vite and laravel-vite-plugin packages work unchanged.

func frontendFiles(frontend string) map[string]string {
	switch frontend {
	case "vue":
		return map[string]string{
			"package.json":                   vuePackageJSON(),
			"vite.config.ts":                 vueViteConfig(),
			"tsconfig.json":                  vueTsconfig(),
			"resources/views/app.jte":        vueRootView(),
			"resources/css/app.css":          appCSS(),
			"resources/js/app.ts":            vueAppTS(),
			"resources/js/pages/Welcome.vue": vueWelcomePage(),
			"resources/js/pages/Error.vue":   vueErrorPage(),
			"public/robots.txt":              "User-agent: *\nDisallow:\n",
		}
	case "svelte":
		return map[string]string{
			"package.json":                      sveltePackageJSON(),
			"vite.config.ts":                    svelteViteConfig(),
			"tsconfig.json":                     svelteTsconfig(),
			"resources/views/app.jte":           svelteRootView(),
			"resources/css/app.css":             appCSS(),
			"resources/js/app.ts":               svelteAppTS(),
			"resources/js/pages/Welcome.svelte": svelteWelcomePage(),
			"resources/js/pages/Error.svelte":   svelteErrorPage(),
			"public/robots.txt":                 "User-agent: *\nDisallow:\n",
		}
	default:
		return map[string]string{
			"package.json":                   packageJSON(),
			"vite.config.ts":                 viteConfig(),
			"tsconfig.json":                  tsconfig(),
			"resources/views/app.jte":        rootView(),
			"resources/css/app.css":          appCSS(),
			"resources/js/app.tsx":           appTSX(),
			"resources/js/pages/Welcome.tsx": welcomePage(),
			"resources/js/pages/Error.tsx":   errorPage(),
			"public/robots.txt":              "User-agent: *\nDisallow:\n",
		}
	}
}

func packageJSON() string {
	return `{
    "private": true,
    "type": "module",
    "scripts": {
        "dev": "vp dev",
        "build": "vp build",
        "build:ssr": "vp build && vp build --ssr",
        "ssr": "node bootstrap/ssr/app.js",
        "types:check": "tsc --noEmit",
        "check": "vp check",
        "check:fix": "vp check --fix"
    },
    "dependencies": {
        "@inertiajs/react": "^3.8.0",
        "@inertiajs/vite": "^3.8.0",
        "@tailwindcss/vite": "^4.3.3",
        "@types/react": "^19.3.0",
        "@types/react-dom": "^19.3.0",
        "@vitejs/plugin-react": "^6.1.1",
        "react": "^19.3.0",
        "react-dom": "^19.3.0",
        "tailwindcss": "^4.3.3",
        "typescript": "^5.9.3",
        "vite": "npm:@voidzero-dev/vite-plus-core@8.3.8001"
    },
    "devDependencies": {
        "@types/node": "^22.13.5",
        "laravel-vite-plugin": "^3.2.0",
        "vite-plus": "1.8.0"
    },
    "overrides": {
        "vite": "npm:@voidzero-dev/vite-plus-core@8.3.8001"
    },
    "engines": {
        "node": "^22.18.0 || ^24.11.0 || >=26.0.0"
    }
}
`
}

func viteConfig() string {
	return `import inertia from '@inertiajs/vite';
import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import laravel from 'laravel-vite-plugin';
import { defineConfig, lazyPlugins } from 'vite-plus';

export default defineConfig({
    lint: {
        ignorePatterns: ['public/**', 'bootstrap/ssr/**', 'build/**'],
        options: { denyWarnings: true, typeAware: true, typeCheck: true },
    },
    fmt: {
        printWidth: 120,
        tabWidth: 4,
        singleQuote: true,
        ignorePatterns: ['**/*.md', 'resources/views/**', 'build/**'],
    },
    plugins: lazyPlugins(() => [
        laravel({
            input: ['resources/css/app.css', 'resources/js/app.tsx'],
            refresh: false,
            detectTls: false,
        }),
        inertia(),
        react(),
        tailwindcss(),
    ]),
    server: {
        host: 'localhost',
        watch: { ignored: ['**/build/**', '**/.gradle/**', '**/.larajava/**', '**/database/**'] },
    },
});
`
}

func tsconfig() string {
	return `{
    "compilerOptions": {
        "target": "ESNext",
        "module": "ESNext",
        "moduleResolution": "bundler",
        "jsx": "react-jsx",
        "strict": true,
        "noEmit": true,
        "isolatedModules": true,
        "esModuleInterop": true,
        "skipLibCheck": true,
        "forceConsistentCasingInFileNames": true,
        "types": ["vite/client", "node"],
        "paths": {
            "@/*": ["./resources/js/*"]
        }
    },
    "include": ["resources/js/**/*.ts", "resources/js/**/*.tsx", "vite.config.ts"]
}
`
}

func rootView() string {
	return `@param io.belac.larajava.inertia.InertiaRoot page
@param io.belac.larajava.views.jte.JteHelpers lv
<!DOCTYPE html>
<html lang="en">
    <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        ${lv.viteReactRefresh()}
        ${lv.vite("resources/js/app.tsx", "resources/js/pages/" + page.component() + ".tsx")}
        ${lv.raw(page.head())}
    </head>
    <body class="antialiased">
        ${lv.raw(page.body())}
    </body>
</html>
`
}

func appCSS() string {
	return `@import 'tailwindcss';

@source '../js';

@source not '../../build';

@theme {
    --font-sans:
        ui-sans-serif, system-ui, sans-serif, 'Apple Color Emoji', 'Segoe UI Emoji', 'Segoe UI Symbol',
        'Noto Color Emoji';
}
`
}

func appTSX() string {
	return `import '../css/app.css';
import { createInertiaApp } from '@inertiajs/react';

void createInertiaApp({
    // The server renders the title and meta tags (Head.merge) and sends them as the head prop.
    serverHead: true,
    progress: {
        color: '#E76F00',
    },
});
`
}

func welcomePage() string {
	return `interface Props {
    appName: string;
    javaVersion: number;
}

const steps = [
    { label: 'This page', path: 'resources/js/pages/Welcome.tsx' },
    { label: 'Its handler', path: 'handlers/Home.java' },
    { label: 'Its route', path: 'routes/Web.java' },
];

export default function Welcome({ appName, javaVersion }: Props) {
    return (
        <div className="flex min-h-screen items-center justify-center bg-stone-50 p-6 text-stone-900 dark:bg-stone-950 dark:text-stone-100">
            <main className="w-full max-w-xl rounded-xl border border-stone-200 bg-white p-10 shadow-sm dark:border-stone-800 dark:bg-stone-900">
                <p className="text-sm font-medium text-orange-600">Larajava on Java {javaVersion}</p>
                <h1 className="mt-2 text-3xl font-semibold tracking-tight">{appName} is running</h1>
                <p className="mt-3 text-stone-600 dark:text-stone-400">
                    The server chose this page and its props; React rendered it. Change any of these and the browser
                    follows.
                </p>

                <ul className="mt-6 divide-y divide-stone-200 text-sm dark:divide-stone-800">
                    {steps.map((step) => (
                        <li key={step.path} className="flex items-center justify-between gap-4 py-3">
                            <span className="text-stone-600 dark:text-stone-400">{step.label}</span>
                            <code className="rounded bg-stone-100 px-2 py-1 font-mono text-xs dark:bg-stone-800">
                                {step.path}
                            </code>
                        </li>
                    ))}
                </ul>
            </main>
        </div>
    );
}
`
}

func errorPage() string {
	return `interface Props {
    error: {
        status: number;
        message: string;
    };
}

export default function Error({ error }: Props) {
    return (
        <div className="flex min-h-screen items-center justify-center bg-stone-50 px-6 text-stone-900 dark:bg-stone-950 dark:text-stone-100">
            <main className="flex items-center gap-4">
                <span className="border-r border-stone-300 pr-4 text-lg font-medium dark:border-stone-700">
                    {error.status}
                </span>
                <p className="text-sm text-stone-600 dark:text-stone-400">{error.message}</p>
            </main>
        </div>
    );
}
`
}

func vuePackageJSON() string {
	return `{
    "private": true,
    "type": "module",
    "scripts": {
        "dev": "vp dev",
        "build": "vp build",
        "build:ssr": "vp build && vp build --ssr",
        "ssr": "node bootstrap/ssr/app.js",
        "types:check": "vue-tsc --noEmit"
    },
    "dependencies": {
        "@inertiajs/vue3": "^3.8.0",
        "@inertiajs/vite": "^3.8.0",
        "@tailwindcss/vite": "^4.3.3",
        "@vitejs/plugin-vue": "^6.0.0",
        "tailwindcss": "^4.3.3",
        "typescript": "^5.9.3",
        "vite": "npm:@voidzero-dev/vite-plus-core@8.3.8001",
        "vue": "^3.5.0"
    },
    "devDependencies": {
        "@types/node": "^22.13.5",
        "laravel-vite-plugin": "^3.2.0",
        "vite-plus": "1.8.0",
        "vue-tsc": "^2.2.0"
    },
    "overrides": {
        "vite": "npm:@voidzero-dev/vite-plus-core@8.3.8001"
    }
}
`
}

func vueViteConfig() string {
	return `import inertia from '@inertiajs/vite';
import tailwindcss from '@tailwindcss/vite';
import vue from '@vitejs/plugin-vue';
import laravel from 'laravel-vite-plugin';
import { defineConfig, lazyPlugins } from 'vite-plus';

export default defineConfig({
    plugins: lazyPlugins(() => [
        laravel({
            input: ['resources/css/app.css', 'resources/js/app.ts'],
            refresh: false,
            detectTls: false,
        }),
        inertia(),
        vue(),
        tailwindcss(),
    ]),
    server: {
        host: 'localhost',
        watch: { ignored: ['**/build/**', '**/.gradle/**', '**/.larajava/**', '**/database/**'] },
    },
});
`
}

func vueTsconfig() string {
	return `{
    "compilerOptions": {
        "target": "ESNext",
        "module": "ESNext",
        "moduleResolution": "bundler",
        "strict": true,
        "noEmit": true,
        "isolatedModules": true,
        "skipLibCheck": true,
        "types": ["vite/client", "node"],
        "paths": {
            "@/*": ["./resources/js/*"]
        }
    },
    "include": ["resources/js/**/*.ts", "resources/js/**/*.vue", "vite.config.ts"]
}
`
}

func vueRootView() string {
	return `@param io.belac.larajava.inertia.InertiaRoot page
@param io.belac.larajava.views.jte.JteHelpers lv
<!DOCTYPE html>
<html lang="en">
    <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        ${lv.vite("resources/js/app.ts", "resources/js/pages/" + page.component() + ".vue")}
        ${lv.raw(page.head())}
    </head>
    <body class="antialiased">
        ${lv.raw(page.body())}
    </body>
</html>
`
}

func vueAppTS() string {
	return `import '../css/app.css';
import { createInertiaApp } from '@inertiajs/vue3';

void createInertiaApp({
    serverHead: true,
    progress: {
        color: '#E76F00',
    },
});
`
}

func vueWelcomePage() string {
	return `<script setup lang="ts">
defineProps<{
    appName: string;
    javaVersion: number;
}>();

const steps = [
    { label: 'This page', path: 'resources/js/pages/Welcome.vue' },
    { label: 'Its handler', path: 'handlers/Home.java' },
    { label: 'Its route', path: 'routes/Web.java' },
];
</script>

<template>
    <div class="flex min-h-screen items-center justify-center bg-stone-50 p-6 text-stone-900 dark:bg-stone-950 dark:text-stone-100">
        <main class="w-full max-w-xl rounded-xl border border-stone-200 bg-white p-10 shadow-sm dark:border-stone-800 dark:bg-stone-900">
            <p class="text-sm font-medium text-orange-600">Larajava on Java {{ javaVersion }}</p>
            <h1 class="mt-2 text-3xl font-semibold tracking-tight">{{ appName }} is running</h1>
            <p class="mt-3 text-stone-600 dark:text-stone-400">
                The server chose this page and its props; Vue rendered it.
            </p>
            <ul class="mt-6 divide-y divide-stone-200 text-sm dark:divide-stone-800">
                <li v-for="step in steps" :key="step.path" class="flex items-center justify-between gap-4 py-3">
                    <span class="text-stone-600 dark:text-stone-400">{{ step.label }}</span>
                    <code class="rounded bg-stone-100 px-2 py-1 font-mono text-xs dark:bg-stone-800">{{ step.path }}</code>
                </li>
            </ul>
        </main>
    </div>
</template>
`
}

func vueErrorPage() string {
	return `<script setup lang="ts">
defineProps<{
    error: {
        status: number;
        message: string;
    };
}>();
</script>

<template>
    <div class="flex min-h-screen items-center justify-center bg-stone-50 px-6 text-stone-900 dark:bg-stone-950 dark:text-stone-100">
        <main class="flex items-center gap-4">
            <span class="border-r border-stone-300 pr-4 text-lg font-medium dark:border-stone-700">{{ error.status }}</span>
            <p class="text-sm text-stone-600 dark:text-stone-400">{{ error.message }}</p>
        </main>
    </div>
</template>
`
}

func sveltePackageJSON() string {
	return `{
    "private": true,
    "type": "module",
    "scripts": {
        "dev": "vp dev",
        "build": "vp build",
        "build:ssr": "vp build && vp build --ssr",
        "ssr": "node bootstrap/ssr/app.js",
        "types:check": "svelte-check --tsconfig ./tsconfig.json"
    },
    "dependencies": {
        "@inertiajs/svelte": "^3.8.0",
        "@inertiajs/vite": "^3.8.0",
        "@sveltejs/vite-plugin-svelte": "^5.0.0",
        "@tailwindcss/vite": "^4.3.3",
        "svelte": "^5.0.0",
        "tailwindcss": "^4.3.3",
        "typescript": "^5.9.3",
        "vite": "npm:@voidzero-dev/vite-plus-core@8.3.8001"
    },
    "devDependencies": {
        "@types/node": "^22.13.5",
        "laravel-vite-plugin": "^3.2.0",
        "svelte-check": "^4.1.0",
        "vite-plus": "1.8.0"
    },
    "overrides": {
        "vite": "npm:@voidzero-dev/vite-plus-core@8.3.8001"
    }
}
`
}

func svelteViteConfig() string {
	return `import inertia from '@inertiajs/vite';
import { svelte } from '@sveltejs/vite-plugin-svelte';
import tailwindcss from '@tailwindcss/vite';
import laravel from 'laravel-vite-plugin';
import { defineConfig, lazyPlugins } from 'vite-plus';

export default defineConfig({
    plugins: lazyPlugins(() => [
        laravel({
            input: ['resources/css/app.css', 'resources/js/app.ts'],
            refresh: false,
            detectTls: false,
        }),
        inertia(),
        svelte(),
        tailwindcss(),
    ]),
    server: {
        host: 'localhost',
        watch: { ignored: ['**/build/**', '**/.gradle/**', '**/.larajava/**', '**/database/**'] },
    },
});
`
}

func svelteTsconfig() string {
	return `{
    "compilerOptions": {
        "target": "ESNext",
        "module": "ESNext",
        "moduleResolution": "bundler",
        "strict": true,
        "noEmit": true,
        "isolatedModules": true,
        "skipLibCheck": true,
        "types": ["vite/client", "node"],
        "paths": {
            "@/*": ["./resources/js/*"]
        }
    },
    "include": ["resources/js/**/*.ts", "resources/js/**/*.svelte", "vite.config.ts"]
}
`
}

func svelteRootView() string {
	return `@param io.belac.larajava.inertia.InertiaRoot page
@param io.belac.larajava.views.jte.JteHelpers lv
<!DOCTYPE html>
<html lang="en">
    <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        ${lv.vite("resources/js/app.ts", "resources/js/pages/" + page.component() + ".svelte")}
        ${lv.raw(page.head())}
    </head>
    <body class="antialiased">
        ${lv.raw(page.body())}
    </body>
</html>
`
}

func svelteAppTS() string {
	return `import '../css/app.css';
import { createInertiaApp } from '@inertiajs/svelte';

void createInertiaApp({
    serverHead: true,
    progress: {
        color: '#E76F00',
    },
});
`
}

func svelteWelcomePage() string {
	return `<script lang="ts">
    let { appName, javaVersion }: { appName: string; javaVersion: number } = $props();

    const steps = [
        { label: 'This page', path: 'resources/js/pages/Welcome.svelte' },
        { label: 'Its handler', path: 'handlers/Home.java' },
        { label: 'Its route', path: 'routes/Web.java' },
    ];
</script>

<div class="flex min-h-screen items-center justify-center bg-stone-50 p-6 text-stone-900 dark:bg-stone-950 dark:text-stone-100">
    <main class="w-full max-w-xl rounded-xl border border-stone-200 bg-white p-10 shadow-sm dark:border-stone-800 dark:bg-stone-900">
        <p class="text-sm font-medium text-orange-600">Larajava on Java {javaVersion}</p>
        <h1 class="mt-2 text-3xl font-semibold tracking-tight">{appName} is running</h1>
        <p class="mt-3 text-stone-600 dark:text-stone-400">
            The server chose this page and its props; Svelte rendered it.
        </p>
        <ul class="mt-6 divide-y divide-stone-200 text-sm dark:divide-stone-800">
            {#each steps as step}
                <li class="flex items-center justify-between gap-4 py-3">
                    <span class="text-stone-600 dark:text-stone-400">{step.label}</span>
                    <code class="rounded bg-stone-100 px-2 py-1 font-mono text-xs dark:bg-stone-800">{step.path}</code>
                </li>
            {/each}
        </ul>
    </main>
</div>
`
}

func svelteErrorPage() string {
	return `<script lang="ts">
    let { error }: { error: { status: number; message: string } } = $props();
</script>

<div class="flex min-h-screen items-center justify-center bg-stone-50 px-6 text-stone-900 dark:bg-stone-950 dark:text-stone-100">
    <main class="flex items-center gap-4">
        <span class="border-r border-stone-300 pr-4 text-lg font-medium dark:border-stone-700">{error.status}</span>
        <p class="text-sm text-stone-600 dark:text-stone-400">{error.message}</p>
    </main>
</div>
`
}
