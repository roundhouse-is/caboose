import type { D1Migration } from "@cloudflare/vitest-plugin";
import type { Env as BoxEnv } from "../src/index.ts";

declare global {
  namespace Cloudflare {
    interface Env extends BoxEnv {
      TEST_MIGRATIONS: D1Migration[];
    }
  }
}
