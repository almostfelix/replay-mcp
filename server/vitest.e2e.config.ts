import { defineConfig } from 'vitest/config';

/** End-to-end tests against a running Minecraft (see README, "End-to-end test"). */
export default defineConfig({
  test: {
    include: ['test/e2e/**/*.e2e.ts'],
    exclude: ['test/e2e/staged/**'],
    environment: 'node',
    testTimeout: 600_000,
    hookTimeout: 300_000,
    fileParallelism: false,
    bail: 1,
    silent: false,
  },
});
