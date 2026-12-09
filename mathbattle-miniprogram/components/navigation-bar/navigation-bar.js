Component({
  options: {
    multipleSlots: true // 在组件定义时的选项中启用多slot支持
  },
  /**
   * 组件的属性列表
   */
  properties: {
    extClass: {
      type: String,
      value: ''
    },
    title: {
      type: String,
      value: ''
    },
    background: {
      type: String,
      value: ''
    },
    color: {
      type: String,
      value: ''
    },
    back: {
      type: Boolean,
      value: true
    },
    loading: {
      type: Boolean,
      value: false
    },
    homeButton: {
      type: Boolean,
      value: false,
    },
    animated: {
      // 显示隐藏的时候opacity动画效果
      type: Boolean,
      value: true
    },
    show: {
      // 显示隐藏导航，隐藏的时候navigation-bar的高度占位还在
      type: Boolean,
      value: true,
      observer: '_showChange'
    },
    // back为true的时候，返回的页面深度
    delta: {
      type: Number,
      value: 1
    },
  },
  /**
   * 组件的初始数据
   */
  data: {
    displayStyle: ''
  },
  lifetimes: {
    attached() {
      let safeAreaTop = 'padding-top: 48px; height: 88px; padding-bottom: 8px;';
      let innerPaddingRight = 'padding-right: 108px';
      let leftWidth = 'width: 108px';
      let isAndroid = false;

      try {
        const rect = typeof wx.getMenuButtonBoundingClientRect === 'function'
          ? wx.getMenuButtonBoundingClientRect()
          : null;
        const deviceInfo = typeof wx.getDeviceInfo === 'function' ? wx.getDeviceInfo() : {};
        const windowInfo = typeof wx.getWindowInfo === 'function' ? wx.getWindowInfo() : {};
        isAndroid = deviceInfo.platform === 'android';

        const top = rect && rect.top > 0
          ? rect.top
          : (windowInfo.safeArea && windowInfo.safeArea.top ? windowInfo.safeArea.top + 4 : 48);
        const capHeight = rect && rect.height > 0 ? rect.height : 32;
        const winWidth = windowInfo.windowWidth > 0 ? windowInfo.windowWidth : 375;
        const rightReserve = rect && rect.left > 0 ? Math.max(96, winWidth - rect.left + 12) : 108;

        innerPaddingRight = `padding-right: ${rightReserve}px`;
        leftWidth = `width: ${rightReserve}px`;
        safeAreaTop = `padding-top: ${top}px; height: ${top + capHeight + 8}px; padding-bottom: 8px`;
      } catch (e) {
        // Fallback defaults above
      }

      this.setData({
        ios: !isAndroid,
        innerPaddingRight,
        leftWidth,
        safeAreaTop
      });
    },
  },
  /**
   * 组件的方法列表
   */
  methods: {
    _showChange(show) {
      const animated = this.data.animated
      let displayStyle = ''
      if (animated) {
        displayStyle = `opacity: ${
          show ? '1' : '0'
        };transition:opacity 0.5s;`
      } else {
        displayStyle = `display: ${show ? '' : 'none'}`
      }
      this.setData({
        displayStyle
      })
    },
    back() {
      const data = this.data
      
      // 只触发事件，完全由页面决定是否执行返回操作
      this.triggerEvent('back', { delta: data.delta }, {});
      
      // 不再自动调用 wx.navigateBack
    }
  },
})
