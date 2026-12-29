import { useState } from "react";
import { Browse } from "../components/Browse";
import { PickedForYou } from "../components/PickedForYou";
import type { Picks } from "../lib/api";
import { useShopper } from "../lib/shopper";

export function Home() {
  const { picks, failed } = useShopper();
  // Popular listings can be the picks and the top of the browse list at once, so the second list
  // carries on where the first one ends. This stays as it was when the picks turn personal, so
  // nothing below jumps around.
  const [popular, setPopular] = useState<Picks | null>(null);
  if (picks?.level === "popular" && picks !== popular) setPopular(picks);

  return (
    <>
      <title>Curio</title>
      <h1 className="visually-hidden">Curio</h1>
      <PickedForYou />
      <Browse shownAbove={picks || failed ? (popular?.items ?? []) : null} />
    </>
  );
}
