# TV search providers

Many Android TV apps publish search results to the system's search: streaming apps, music apps, SmartTube, VLC. The
app can find these **TV search providers** and show their results as extra rows next to the SmartTube and Nuvio results.
It uses ordinary app permissions only. No root, no system signature, no Google app.

## Setting it up

Settings › Search › **TV search providers**.

1. The app lists every installed app that takes search requests.
2. It tries each one once and shows what it can do:
   - **results as cards**: the app's results can be read, and they get a row of cards;
   - **opens its own search (results need a system permission)**: the app keeps its results for system apps, see below;
   - **opens its own search**: the app takes searches but publishes no results.
3. Tick the apps you want. Each ticked app gets its own row under the search results.

Over adb or in `config.json`, the setting is a comma-separated list of package names:

```
adb shell am broadcast --include-stopped-packages -n com.voiceasistanttv.stt/.ConfigReceiver -a com.voiceasistanttv.stt.CONFIG \
  --es tvProviders org.smarttube.stable,com.jio.media.jiotvplus
```

Leave it empty to turn the feature off (the default).

## How it works

- **Discovery:** activities that handle `android.intent.action.SEARCH`, with their `android.app.searchable` metadata
  (`searchSuggestAuthority`, `searchSuggestPath`, `searchSuggestSelection`, `searchSuggestIntentAction`,
  `searchSuggestIntentData`). This is the data Android's SearchManager uses for the system search.
- **Query:** `content://<authority>[/<path>]/search_suggest_query[/<text>]?limit=12`, with the text as a selection
  argument when the app declares a selection. Each provider is asked in parallel, with a 6-second limit.
- **Cards:** `suggest_text_1` (title), `suggest_text_2` and `suggest_production_year` (second line),
  `suggest_result_card_image` or `suggest_icon_1` (picture: http(s), `content://` and `android.resource://` all work).
- **Opening a card:** the row's `suggest_intent_action` / `suggest_intent_data` (+ `suggest_intent_data_id`) and
  `suggest_intent_extra_data`, falling back to the app's searchable defaults. As in the system search, the intent goes
  explicitly to the app's searchable activity: many apps use private row actions (`GLOBALSEARCH`, `search/<id>`) that
  match no intent filter.

## Apps that keep their results for system apps

Some apps protect their provider with `android.permission.GLOBAL_SEARCH`. Android grants that permission only to
system apps (it is `signature|privileged`). No ordinary app can read those results, and neither can adb without root.
For these apps, and for apps without a provider, the row has one **Search in <app>** card. It opens the app's own search
screen with your words (`ACTION_SEARCH` + `SearchManager.QUERY`), which every app can do.

## Checked on a JHSB200 (Android 11), as an ordinary app

Query "interstellar", warm apps:

| App | Result | Opening a card |
|---|---|---|
| SmartTube | results as cards (12, ~1.5 s) | normal videos play; a YouTube *Movies* entry opens SmartTube's channel page, which keeps loading (SmartTube's handling) |
| JioTV+ (`com.jio.media.jiotvplus`) | results as cards (5) | opens the title's detail page |
| JioSaavn (`com.jio.media.jiobeats`) | results as cards (5) | opens the album |
| Stremio | results as cards (5) | not tried |
| JioNews (`com.jio.media.jionewsstb`) | results as cards (none for a film title, as expected) | — |
| Hotstar, VLC | `GLOBAL_SEARCH`: *Search in <app>* | Hotstar opens (at its profile picker) |
| discovery+ | no answer within 6 s: *Search in <app>* | not tried |

Apps that take `ACTION_SEARCH` without searchable metadata (test shims, intent catchers) are not listed.

## Privacy

The words you searched for go to the ticked apps' providers, which run on the TV. What an app does with them (for example
asking its own servers) is up to that app. Nothing is sent anywhere else.
