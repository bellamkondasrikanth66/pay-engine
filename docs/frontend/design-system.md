# Design system

The look of PayEngine: quiet, dense and readable, with one accent colour.

| Light | Dark |
| ----- | ---- |
| ![Overview in the light theme](images/overview-light.png) | ![Overview in the dark theme](images/overview-dark.png) |

## Principles

- Numbers come first. Decoration that carries no information is left out.
- Burnt orange marks the one main action, the selected item and the current period. It is not a decoration.
- Cards have a thin border and hardly any shadow. There are no gradients except the faint areas under the
  lines of the charts.
- Status is always a colour **and** a word.
- An amount is never cut off. Long ones become smaller or wrap.

## Colours

All colours are variables in [globals.css](../../frontend/src/styles/globals.css). Components use their
names, such as `bg-card` or `text-muted-foreground`, and never a colour of their own. So a new colour needs
two values in this file and nothing else.

| Token                | Light     | Dark      | For                                      |
| -------------------- | --------- | --------- | ---------------------------------------- |
| `background`         | `#f8f9fa` | `#101010` | Page                                     |
| `card`               | `#ffffff` | `#191919` | Cards and tables                         |
| `foreground`         | `#18181b` | `#f5f5f5` | Text                                     |
| `muted-foreground`   | `#71717a` | `#a1a1aa` | Secondary text                           |
| `subtle-foreground`  | `#5f5f68` | `#b4b4bb` | Secondary text on a tinted surface       |
| `border`             | `#e4e4e7` | `#303030` | Lines                                    |
| `primary`            | `#dc713f` | `#dc713f` | Main action, selection, current period   |
| `primary-foreground` | `#20110a` | `#20110a` | Text on the main action                  |
| `brand-text`         | `#9c4217` | `#f8a676` | The accent as text                       |
| `success-text`       | `#1b6b3c` | `#6ddc92` | Completed                                |
| `warning-text`       | `#85530c` | `#f3bd62` | In review, unknown                       |
| `destructive-text`   | `#b42121` | `#f98d8d` | Declined, errors                         |

`primary` as text on white has a contrast of only 3.2:1, and white text on it is no better. That is why
text uses `brand-text`, and buttons have dark text.

### Colours of a status

A payment has the same colour in lists, details, the timeline and the status chart:

| Token              | Light     | Dark      | Means                                       |
| ------------------ | --------- | --------- | ------------------------------------------- |
| `status-completed` | `#249c74` | `#35aa76` | Completed                                   |
| `status-review`    | `#c98510` | `#bd9121` | Under review, or waiting for a person       |
| `status-declined`  | `#cc272e` | `#d02940` | Rejected or failed                          |
| `status-refunded`  | `#4160a7` | `#6295d4` | Refunded, or a refund in progress           |
| `status-other`     | `#8e8e98` | `#a1a1aa` | In progress                                 |

- They colour dots and segments, which have a contrast of at least 3:1 to a card. The words beside them use the
  darker or lighter `*-text` tokens, with at least 4.5:1.
- The first four were checked in both themes for red-green and blue-yellow colour blindness. Every pair stays
  apart. Still, a word is always beside the colour, and the chart has a legend with the numbers.
- Burnt orange is not among them, because it means "selected" and "main action".

### Diagrams

The [diagrams of simulations](../architecture/simulation-lab.md#the-diagrams) use the same colours, each with a symbol
and a word:

| State         | Colour       | Symbol     |
| ------------- | ------------ | ---------- |
| Done          | Green        | Check mark |
| Duplicate     | Grey         | Two sheets |
| In progress   | Burnt orange | Dots       |
| Waiting       | Amber        | Hourglass  |
| Refused, lost | Red          | Cross      |
| Returned      | Blue         | Arrow back |
| Not reached   | Grey         | None       |

- A dashed border means a concept without an event of its own.
- A dashed line was not used, or broke off.
- A halo marks what the current step has changed.

### Charts

- The line of the current period is burnt orange. The area under it fades out towards the axis.
- Up to 12 points are marked with dots, so that a few payments do not look like a continuous development.
- A line ends at the present. Hours and days without payments are zero, because that is what the service counted.

## Themes

- Without a choice, the page follows the operating system, also while it is open.
- The switch in the header stores a choice in `localStorage` as `payengine.theme`. Other tabs follow.
- A small script in [index.html](../../frontend/index.html) sets the theme before the first paint, so the
  page never flashes in the wrong colours.
- Colours fade for a moment after the switch is used, and at no other time.

## Typography

Inter is a part of the build, so no request goes to a font service. The basic size is 15 pixels. Amounts,
counts and times use digits of equal width, so columns line up.

| Use           | Size and weight            |
| ------------- | -------------------------- |
| Page title    | 34 px, or 28 px on phones, bold |
| Key figure    | Up to 32 px, bold          |
| Card title    | 18 px, semibold            |
| Text          | 15 px                      |
| Secondary     | 14 px                      |

## Shape

Corners have 12 pixels on cards and dialogs, 8 on buttons and inputs, and 6 or 4 on small parts.

## Screen sizes

| Width            | Layout                                                                      |
| ---------------- | --------------------------------------------------------------------------- |
| From 1136 px     | All links in the header                                                     |
| 900 to 1135 px   | Four links, and the others behind "More"                                    |
| Below 900 px     | The navigation is a drawer                                                  |
| Below 768 px     | Tables become lists, and the payment drawer opens from below                |

## Components

| Component                      | Use it for                                                                |
| ------------------------------ | ------------------------------------------------------------------------- |
| `MoneyDisplay`                 | Every amount                                                              |
| `StatusBadge`                  | A status with its word and colour                                         |
| `DataTable`                    | Every table. It takes a second form for phones                            |
| `RowLink`                      | The one real link that makes a whole row clickable                        |
| `Notice`                       | A message in the page, optionally announced to screen readers             |
| `EmptyState`, `ErrorState`     | No data, and no answer. They must never look alike                        |
| `ResponsiveDrawer`             | Details and longer forms. It comes from the side, or from below on phones |
| `DateRangeSelector`            | Every period                                                              |
| `Tabs`                         | Parts of one page that nobody needs at the same time                      |
| `Tooltip`                      | The name of a button that has only a symbol. Never the only place of an information |

## Accessibility

The goal is level AA of WCAG 2.2.

- Everything works with the keyboard. Dialogs keep the focus, and give it back when they close.
- The focus is always visible for people who use the keyboard. In the header, the ring surrounds the words of a link,
  while the whole height can be clicked. A click with the mouse shows no ring.
- Every form field has a label. Errors are connected to their field, and the first one gets the focus.
- Charts have a table with the same numbers for screen readers.
- Results of a payment are announced.
- A diagram has a description and a list of its steps. A replay announces a step only when somebody moves by hand.
- Without animations, if the system asks for reduced motion.

[Automatic checks](testing.md) cover the contrast and structure of all pages in both themes. Nobody has tested
the application with a screen reader yet.
