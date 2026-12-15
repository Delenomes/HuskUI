# HuskUI

## CubeClash's Husk Advanced Utility Mod.

- Currently in early development.

## Features:

### Catalogue

- A JEI-inspired menu, accessible in the inventory screen, that contains lots of information on Husk-specific items and containers.
- Click an item to see where it drops from and how often!
- Click a container to view its loot table.

### Raid Planner

- Override of the 'Queue' menu that adds an interactive map that you can work with to learn the map and plan your route for the raid.

### Checklist

- Make a checklist of items you are looking for, and the mod will guide you to where to look for them.

### Minimap

- When in a raid, renders the map on screen with enhanced UI elements.
- Shows icons on the map where you can find containers related to items from your checklist.

### Container Tracker

- Once container is tracked, it shows a marker for its instances on the minimap and creates a ghost container on all known spots. After a ghost container comes into a line of sight, the mod checks if there's a real container in its place, and if there's not, then ghost container is replaced with a sign that indicates container spot.

### Stash Viewer

- See all your stash chests in one screen, with a search bar and a dupes highlighter.

### Miscellaneous

- Automatically return to Hideout when put in spectator.
- Autosearch container 1s after opening it.

## Player contribution.

Calculating the approximate drop chance of each item requires a lot of data from the game, much more than a single player can realistically get on their own. To accumulate that data, **the mod occasionally sends gameplay-related data to a private server owned exclusively by me**. The data includes your full search history, uploaded on logout, and a raid overview, containing rough movement path and what containers and locked doors you saw. This data is then used to generated summed up and anonymized configs of server items, their drop chances, containers and their spots, locked doors, their locations and matching keys. These configs are downloaded by everyone on log on. The data is stored and processed on a private VPS that only I have access to.
