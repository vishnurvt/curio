import { Browse } from "../components/Browse";
import { PickedForYou } from "../components/PickedForYou";

export function Home() {
  return (
    <>
      <title>Curio</title>
      <h1 className="visually-hidden">Curio</h1>
      <PickedForYou />
      <Browse />
    </>
  );
}
