import { readFileSync } from "node:fs";
import { parseArgs } from "node:util";
import { ANSWER_STATES, isAnswerState } from "../../shared/protocol.ts";
import { answer, fetchAll, openKept, show, type Box } from "./commands.ts";
import { oneLine } from "./sanitize.ts";
import { deleteReports, makeKeyPair, tidy } from "./store.ts";

const USAGE = `The desk for reports to Caboose

  keygen  --key-dir DIR --key-id N
  fetch   --url URL --key-dir DIR --reports-dir DIR
  open    --key-dir DIR --reports-dir DIR --report-id ID
  show    --reports-dir DIR --report-id ID
  answer  --url URL --reports-dir DIR --report-id ID --state STATE < message.txt
  delete  --reports-dir DIR --report-id ID
  tidy    --reports-dir DIR

STATE: ${ANSWER_STATES.join(", ")}
fetch and answer read the secret of the box from CABOOSE_DESK_SECRET.
`;

const { values, positionals } = parseArgs({
  allowPositionals: true,
  options: {
    url: { type: "string" },
    "key-dir": { type: "string" },
    "key-id": { type: "string" },
    "reports-dir": { type: "string" },
    "report-id": { type: "string" },
    state: { type: "string" },
  },
});

function need(name: keyof typeof values): string {
  const value = values[name];
  if (!value) throw new Error(`--${name} is missing`);
  return value;
}

function box(): Box {
  const secret = process.env.CABOOSE_DESK_SECRET;
  if (!secret) throw new Error("CABOOSE_DESK_SECRET is not set");
  return { url: need("url"), secret };
}

function say(text: string): void {
  process.stdout.write(`${text}\n`);
}

async function run(command: string | undefined): Promise<void> {
  switch (command) {
    case "keygen":
      return say(`Public key: ${await makeKeyPair(need("key-dir"), Number(need("key-id")))}`);
    case "fetch":
      return say(
        JSON.stringify(await fetchAll(box(), need("key-dir"), need("reports-dir")), null, 2),
      );
    case "open":
      await openKept(need("key-dir"), need("reports-dir"), need("report-id"));
      return say("Opened");
    case "show":
      return say(show(need("reports-dir"), need("report-id")));
    case "answer": {
      const state = need("state");
      if (!isAnswerState(state)) throw new Error(`--state is one of ${ANSWER_STATES.join(", ")}`);
      const message = readFileSync(0, "utf8").trim();
      await answer(box(), need("reports-dir"), need("report-id"), state, message);
      return say("Answered");
    }
    case "delete":
      return say(
        deleteReports(need("reports-dir"), [need("report-id")]).length > 0
          ? "Deleted"
          : "There was nothing",
      );
    case "tidy":
      return say(
        JSON.stringify(tidy(need("reports-dir"), Math.floor(Date.now() / 1000)), null, 2),
      );
    default:
      return say(USAGE);
  }
}

run(positionals[0]).catch((fault: unknown) => {
  process.stderr.write(`${oneLine(fault instanceof Error ? fault.message : "It did not work")}\n`);
  process.exitCode = 1;
});
