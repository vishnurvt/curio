import { Link } from "react-router";

export function Missing() {
  return (
    <div className="missing">
      <title>Not found · Curio</title>
      <h1>There's nothing here</h1>
      <p>
        The listing or page doesn't exist. <Link to="/">Go to the shop</Link>
      </p>
    </div>
  );
}
