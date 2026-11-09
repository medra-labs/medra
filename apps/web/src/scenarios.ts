import { Scenario, checkScenario } from "@medra/contract";
import deadline from "@medra/contract/scenarios/deadline.json";
import habit from "@medra/contract/scenarios/habit.json";
import hire from "@medra/contract/scenarios/hire.json";
import library from "@medra/contract/scenarios/library.json";
import ask from "@medra/contract/scenarios/ask.json";
import conversations from "@medra/contract/scenarios/conversations.json";
import genui from "@medra/contract/scenarios/genui.json";
import clarify from "@medra/contract/scenarios/clarify.json";
import handoff from "@medra/contract/scenarios/handoff.json";
import steer from "@medra/contract/scenarios/steer.json";
import cant from "@medra/contract/scenarios/cant.json";
import away from "@medra/contract/scenarios/away.json";
import rain from "@medra/contract/scenarios/rain.json";
import bedtime from "@medra/contract/scenarios/bedtime.json";
import miniapp from "@medra/contract/scenarios/miniapp.json";
import memory from "@medra/contract/scenarios/memory.json";
import connections from "@medra/contract/scenarios/connections.json";
import adapts from "@medra/contract/scenarios/adapts.json";
import answers from "@medra/contract/scenarios/answers.json";
import tap from "@medra/contract/scenarios/tap.json";
import offers from "@medra/contract/scenarios/offers.json";
import makeapp from "@medra/contract/scenarios/makeapp.json";
import morning from "@medra/contract/scenarios/morning.json";
import inapp from "@medra/contract/scenarios/inapp.json";

// The scenarios are checked on load, so a broken one fails loudly instead of showing a blank phone.
export const scenarios: Scenario[] = [ask, conversations, answers, tap, offers, genui, clarify, handoff, steer, cant, rain, deadline, bedtime, morning, away, habit, miniapp, makeapp, inapp, hire, library, memory, connections, adapts].map((raw) => {
  const scenario = Scenario.parse(raw);
  const problems = checkScenario(scenario);
  if (problems.length) throw new Error(`${scenario.id}: ${problems.join("; ")}`);
  return scenario;
});
