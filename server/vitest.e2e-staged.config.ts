import { defineConfig } from 'vitest/config';

/** End-to-end test on the staged Carpet scene (github.com/almostfelix/carpet-actors). */
export default defineConfig({
  test: {
    include: ['test/e2e/staged/**/*.e2e.ts'],
    environment: 'node',
    testTimeout: 600_000,
    hookTimeout: 300_000,
    fileParallelism: false,
    bail: 1,
    silent: false,
  },
});
