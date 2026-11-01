# Getting Medra to other people

Notes from a talk on 2026-11-01. Nothing here is built. The figures and rules come from memory or from third-party
pages, so check each one at its source before relying on it.

## The problem

Medra is a launcher plus a server. Today each person runs their own server (`docs/SELF-HOSTING.md`: Docker Compose, a QR
to pair the phone, an HTTPS address from Tailscale, Cloudflare Tunnel or a proxy). That suits people who already run
servers. Most people will not, and asking them to swap their launcher is already a lot.

## Two ways to run the server

- **Hosted by us.** A person installs the app, makes an account and gets a server of their own, with no setup. It is
  the only route for people who do not run servers. We pay for the hosting, the backups and the model calls, and we
  hold their data.
- **Self-hosted.** The person runs it, as now. It costs us nothing per user and keeps their data with them.

The direction, with Jose's approval: offer both. Hosted is where people start; self-hosting stays open as a way out and
as the route for people who prefer it. The app is the same either way and only changes which server it points to.

What hosting needs that does not exist yet: one server serving many people with their data kept apart, accounts (today
"a server is one person" and there are none), and a limit on what each person can spend on models.

## Lowering the first step

Replacing the launcher is a big ask, so these are ideas, not decisions:

- Say clearly that the old launcher is one tap away, and make going back easy.
- A single piece (the Despertador, Tiempo) that works as a normal app, so someone can try it without changing anything.
- A spare phone or tablet, where nothing is at stake.
- People who already want a calmer phone, rather than people content with theirs.

## Law: GDPR and model providers

If we host, we are the controller of other people's data. That means a privacy policy, a legal basis, deletion on
request and a server in the EU. It is paperwork, done once.

Model providers are the sharp edge:

- A model's API that sends data to servers outside the EU needs a legal basis for the transfer. DeepSeek's own API
  sends data to China, and European regulators have questioned it. Its open weights are different: run on an EU host
  or our own machine, the data stays in the EU.
- Providers with an EU region and a data processing agreement (DPA) are the shortest route. List them as
  sub-processors in the privacy policy.
- If each person brings their own model key, part of the burden moves to them, but our servers still process their data.

The default model today is DeepSeek (`docs/SELF-HOSTING.md`). That is fine for a person's own server. It is not
fine as the default of a hosted service until the transfer question is settled.

## Google Play

A backend is normal for an app. What Play asks for, as far as I know:

- A privacy policy and the Data safety form.
- Account deletion from inside the app and from a web page.
- For AI-generated content, a way for the user to report it.
- A developer account (a one-off fee). A personal account may need a closed test with a set number of testers before
  publishing. Check whether that still holds.

The one real risk: Play forbids downloading new executable code outside the package. Apps the assistant builds are web
pages shown in a WebView, which normally fits. Native code would not. This needs confirming before any design depends on it.

## Taking the server to a person

For the self-hosted route, in order of effort for us:

1. Docker Compose with a one-line install and a QR to pair. Exists.
2. One-click templates on providers (Railway, Render, Hetzner, DigitalOcean). The person pays the provider.
3. A ready-made box (mini PC or NAS with Medra installed), like Home Assistant Green. Costly, so only with demand.

A server at home usually has no public address, so it needs a tunnel. That is where most people get stuck, and a VPS
does not have the problem.

## Open

- What one person costs per month in models and storage. The Despertador's shadow week gives real figures.
- Free, paid, or bring-your-own-key.
- Whether Medra is sold as a whole launcher or also as single pieces.
