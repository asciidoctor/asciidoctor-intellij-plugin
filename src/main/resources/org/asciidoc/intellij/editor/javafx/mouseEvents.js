if (window.__IntelliJTools === undefined) {
  window.__IntelliJTools = {}
}

window.__IntelliJTools.addMouseHandler = function () {
  function listenMouseWheel(event) {
    if (event.ctrlKey) {
      // the plugin tracks the zoom: stop the browser from zooming on its own, as it would lose the zoom on the next reload
      event.preventDefault();
      window.JavaPanelBridge.zoomDelta(event.deltaY);
    }
  }
  function listenMouseButtons(event) {
    // left+right or middle button
    if (event.buttons === 3 || event.buttons === 4) {
      event.preventDefault();
      window.JavaPanelBridge.zoomReset();
    }
  }
  if (!window.__IntelliJTools.mouseWheelListenerAdded) {
    window.__IntelliJTools.mouseWheelListenerAdded = true;
    // wheel listeners on the document are passive by default, which would ignore preventDefault()
    document.addEventListener('wheel', listenMouseWheel, { passive: false });
  }
  const el = document.querySelector('body');
  el.onmousedown = listenMouseButtons
}
