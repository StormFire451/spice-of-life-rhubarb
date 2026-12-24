# Spice of Life Rhubarb

Eat a varied diet, earn extra hearts. A food diversity mod in the style of Spice of Life, where what a food is worth depends on how much work it takes to make.

**Minecraft 1.21.1 · NeoForge 21.1+ · works with any modpack · server only by default**

## How it works

Every food gets a **complexity** score, worked out automatically when the server starts. About half comes from how filling it is, half from the effort behind it:

- how many crafting steps its whole recipe tree has, and how long processing takes
- which stations and tools it needs, priced from their own recipes
- how hard the raw ingredients are to get: farmed, mined, dropped by mobs, found in the Nether or End
- small bonuses for fancy ingredients such as gold

The scale is linear and starts from an apple at 0.6. The game remembers your last 500 meals, and each different food adds its score to your **food diversity**, a little less the longer ago you ate it. Reach a threshold and you gain a heart; by default there are 28 to earn. By default your history resets when you die.

Modded recipes are picked up without setup, and anything you disagree with can be overridden.

## Two modes

Set by `serverOnly` in `config/solrhubarb/common.json` (restart after changing):

- **`true` (default):** only the server needs the mod. Players use the commands below.
- **`false`:** every player needs the mod too, with the same setting in their own config. Adds:
  - tooltips with a food's complexity and what eating it now would do for your diversity
  - a food book and diet screen
  - the lunch bag, lunchbox and golden lunchbox, which pick the food that helps your diet most. Seagulls from Alex's Mobs can steal a lunch bag with food in it, but never a lunchbox

## Commands

| Command | Who | What it does |
|---|---|---|
| `/rhubarb diversity` | everyone | Your diversity and rewards (ops can add a player name) |
| `/rhubarb eaten [page]` | everyone | The meals it remembers |
| `/rhubarb explain [item]` | everyone | Why a food has its score |
| `/rhubarb clear` | everyone | Forget your own history (ops can add a player name) |
| `/rhubarb reload` | ops | Re-read the config |
| `/rhubarb dump` | ops | Write every food's score to a file |

## Configuration

`config/solrhubarb/common.json` explains every setting inside the file: the scale, effort weights, ingredient costs, bonuses, rewards and penalties, a food filter, exact overrides per food, and `extraRecipes` for foods made by hand in the world.

## Coming from Spice of Life: Onion

Rhubarb replaces Onion, so remove Onion's jar. Food history, lunchboxes and food books carry over, and settings are imported from `config/solonion.json` on the first start. Meals eaten before the switch keep their old value until they drop off the list, so nobody loses hearts that day. Make a backup first.

Rhubarb is its own code and art, inspired by [Spice of Life: Onion](https://github.com/LiteMing/Spice-of-life-onion) and the Spice of Life mods before it. It is not affiliated with them.

## Building

Needs JDK 21. Run `./gradlew build`; the jar lands in `build/libs/`. `./gradlew runServer` writes every food's score to `run/solrhubarb-dump.csv` and stops.

## License

All rights reserved. The source is public so you can read it and see what the mod does. Please ask before redistributing it or reusing the code.
