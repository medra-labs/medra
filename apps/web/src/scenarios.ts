import { Scenario, checkScenario } from "@medra/contract";
import deadline from "@medra/contract/scenarios/deadline.json";
import habit from "@medra/contract/scenarios/habit.json";
import hire from "@medra/contract/scenarios/hire.json";
import away from "@medra/contract/scenarios/away.json";

// The scenarios are checked on load, so a broken one fails loudly instead of showing a blank phone.
export const scenarios: Scenario[] = [deadline, habit, hire, away].map((raw) => {
  const scenario = Scenario.parse(raw);
  const problems = checkScenario(scenario);
  if (problems.length) throw new Error(`${scenario.id}: ${problems.join("; ")}`);
  return scenario;
});
