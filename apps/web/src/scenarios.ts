import { Scenario, checkScenario } from "@medra/contract";
import deadline from "@medra/contract/scenarios/deadline.json";
import habit from "@medra/contract/scenarios/habit.json";
import hire from "@medra/contract/scenarios/hire.json";
import library from "@medra/contract/scenarios/library.json";
import away from "@medra/contract/scenarios/away.json";
import rain from "@medra/contract/scenarios/rain.json";
import bedtime from "@medra/contract/scenarios/bedtime.json";
import miniapp from "@medra/contract/scenarios/miniapp.json";
import memory from "@medra/contract/scenarios/memory.json";
import connections from "@medra/contract/scenarios/connections.json";
import adapts from "@medra/contract/scenarios/adapts.json";

// The scenarios are checked on load, so a broken one fails loudly instead of showing a blank phone.
export const scenarios: Scenario[] = [rain, deadline, bedtime, away, habit, miniapp, hire, library, memory, connections, adapts].map((raw) => {
  const scenario = Scenario.parse(raw);
  const problems = checkScenario(scenario);
  if (problems.length) throw new Error(`${scenario.id}: ${problems.join("; ")}`);
  return scenario;
});
