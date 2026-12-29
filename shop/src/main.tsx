import "@fontsource-variable/geist";
import "./styles/tokens.css";
import "./styles/shop.css";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { createBrowserRouter, RouterProvider } from "react-router";
import { routes } from "./app";
import { Api } from "./lib/api";
import { startAtTop } from "./lib/scroll";
import { visitorId } from "./lib/visitor";

const root = document.getElementById("root");
if (!root) throw new Error("index.html has no #root element");

startAtTop();
createRoot(root).render(
  <StrictMode>
    <RouterProvider router={createBrowserRouter(routes(new Api(visitorId())))} />
  </StrictMode>,
);
