import type { RouteObject } from "react-router";
import { Shell } from "./components/Shell";
import type { Api } from "./lib/api";
import { ShopperProvider } from "./lib/shopper";
import { Broken } from "./pages/Broken";
import { Home } from "./pages/Home";
import { Item } from "./pages/Item";
import { Missing } from "./pages/Missing";

export function routes(api: Api): RouteObject[] {
  return [
    {
      element: (
        <ShopperProvider api={api}>
          <Shell />
        </ShopperProvider>
      ),
      errorElement: <Broken />,
      children: [
        { index: true, element: <Home /> },
        { path: "item/:id", element: <Item /> },
        { path: "*", element: <Missing /> },
      ],
    },
  ];
}
