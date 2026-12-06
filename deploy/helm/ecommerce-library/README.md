# E-commerce chart library

This chart is a noninstallable library. The seven application charts under each
service module call its named templates; it does not create an umbrella release.

Each application chart commits its exact packaged library dependency and lock
file. Normal render, install and upgrade operations use that packaged copy.
Changing library source alone cannot change a deployed application chart.

For a library change, increment this library version, update the selected
consumer chart dependency version, run `helm dependency update` for that consumer,
review its package and Chart.lock changes, and increment the consumer chart version.
Promote and upgrade each service release deliberately. Do not rebuild every
consumer dependency as part of an ordinary service deployment.
