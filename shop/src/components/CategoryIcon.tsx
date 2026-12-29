import {
  Armchair,
  Blocks,
  Camera,
  Car,
  Clock,
  Coffee,
  FileText,
  Gem,
  Lamp,
  Package,
  Puzzle,
  Rabbit,
  Radio,
  Shirt,
  Shapes,
  Spool,
  SquareStack,
  Swords,
  ToyBrick,
  Baby,
  Trophy,
  type LucideIcon,
} from "lucide-react";
import { createElement } from "react";
import type { Listing } from "../lib/api";

/** First match wins. Anything unknown gets a plain box. */
const ICONS: [RegExp, LucideIcon][] = [
  [/trading-cards/, SquareStack],
  [/action-figures/, Swords],
  [/dolls/, Baby],
  [/stuffed|plush/, Rabbit],
  [/building/, ToyBrick],
  [/games|puzzles/, Puzzle],
  [/vehicles|remote-control|diecast/, Car],
  [/sports|memorabilia/, Trophy],
  [/collectibles-hobbies/, Shapes],
  [/jewelry/, Gem],
  [/camera|photo/, Camera],
  [/clock|watch/, Clock],
  [/lamp|light/, Lamp],
  [/electronics|radio/, Radio],
  [/paper|ephemera|book|magazine/, FileText],
  [/serving|kitchen|glass|mug|plate/, Coffee],
  [/home-decor|furniture|houseware/, Armchair],
  [/clothing|accessories|bags|shoes/, Shirt],
  [/supplies|craft/, Spool],
  [/^toys|learning|preschool/, Blocks],
];

function match(text: string): LucideIcon | undefined {
  return ICONS.find(([pattern]) => pattern.test(text))?.[1];
}

/** The narrow type decides when it can, so a camera among electronics looks like a camera. */
function iconFor(listing: Listing): LucideIcon {
  return match((listing.subcategory ?? "").toLowerCase()) ?? match(listing.categorySlug) ?? Package;
}

export function CategoryIcon({ listing, size = 20 }: { listing: Listing; size?: number }) {
  return createElement(iconFor(listing), {
    size,
    strokeWidth: 1.5,
    "aria-hidden": true,
    focusable: false,
  });
}
