import "@fontsource-variable/geist";
import "./styles/tokens.css";
import "./styles/shop.css";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./app";
import { Api } from "./lib/api";
import { visitorId } from "./lib/visitor";

const root = document.getElementById("root");
if (!root) throw new Error("index.html has no #root element");

createRoot(root).render(
  <StrictMode>
    <App api={new Api(visitorId())} />
  </StrictMode>,
);
